package io.github.luka380.peermarket.node.shard

import io.github.luka380.peermarket.node.NodeRuntime
import io.github.luka380.peermarket.node.topology.Overlay
import io.github.luka380.peermarket.shared.NodeId
import io.github.luka380.peermarket.shared.Peer
import io.github.luka380.peermarket.shared.Ring
import io.github.luka380.peermarket.shared.ShardGroup
import io.github.luka380.peermarket.shared.Shards
import io.github.luka380.peermarket.shared.protocol.CanHold
import io.github.luka380.peermarket.shared.protocol.Install
import io.github.luka380.peermarket.shared.protocol.Message
import io.github.luka380.peermarket.shared.protocol.Ok
import io.github.luka380.peermarket.shared.protocol.Refusal
import io.github.luka380.peermarket.shared.protocol.Refused
import io.github.luka380.peermarket.shared.protocol.Seal
import io.github.luka380.peermarket.shared.protocol.ShardState
import io.github.luka380.peermarket.shared.protocol.StateRequest
import io.github.luka380.peermarket.shared.protocol.SyncReply
import kotlinx.coroutines.delay

/**
 * Moves shards to other nodes when nodes come and go, so that every shard always has enough copies.
 *
 * 1. A majority of the old group agrees on the new group.
 * 2. A majority of the old group is sealed. From then on the old group can confirm nothing any more, and the sealed
 *    members together know everything it has ever confirmed.
 * 3. What they have stored is given to the new group, which works as soon as a majority of it has received it.
 *
 * Every step can be repeated, and any member of the old group can finish what another has begun.
 */
class GroupKeeper(
    private val self: Peer,
    private val runtime: NodeRuntime,
    private val overlay: Overlay,
    private val store: ReplicaStore,
    private val directory: ShardDirectory,
    private val register: ListingRegister,
    private val replicas: Int,
    private val isGone: (NodeId) -> Boolean,
    /** Tells the neighbours about a new group. Others hear of it in the regular exchange with theirs. */
    private val announce: (ShardGroup) -> Unit,
) {
    private val busy = HashSet<Int>()

    /** What the ring recommended last time. A recommendation has to be repeated before anything is moved. */
    private val recommended = HashMap<Int, List<NodeId>>()
    private val behindSince = HashMap<Int, Long>()

    /** Since when a shard could only get a smaller group. Other nodes may still turn up, or come back. */
    private val shrinkingSince = HashMap<Int, Long>()
    private var leaving = false

    /** Looks after all shards for which this node has some responsibility. */
    fun round() {
        val shards = store.all.map { it.group.shard } + directory.all().filter { self.id in it }.map { it.shard }
        behindSince.keys.retainAll(shards.toSet())
        shrinkingSince.keys.retainAll(shards.toSet())
        for (shard in shards.distinct()) {
            if (!busy.add(shard)) continue
            runtime.launch {
                try {
                    lookAfter(shard)
                } finally {
                    busy -= shard
                }
            }
        }
    }

    /** The member that acts for the group: the first one that is alive. */
    fun isInCharge(group: ShardGroup): Boolean = group.members.firstOrNull { !isGone(it.id) }?.id == self.id

    private suspend fun lookAfter(shard: Int) {
        val newest = directory[shard] ?: return
        val replica = store[shard]
        when {
            replica != null && replica.group.epoch >= newest.epoch -> {
                behindSince -= shard
                replica.tidy(EMPTY_LEASE_MS)
                val rank = replica.group.members.indexOfFirst { it.id == self.id }
                val undecided = replica.undecidedSince?.let { runtime.now() - it } ?: 0
                if (undecided > FINISH_AFTER_MS * (rank + 2)) {
                    // Several members may see this. If all acted at once, they would only outbid each other.
                    if (runtime.random.nextInt(replica.group.members.size) == 0) settle(replica.group)
                } else if (leaving || isInCharge(replica.group)) {
                    improve(replica.group)
                }
            }

            self.id in newest && fetchState(newest) -> behindSince -= shard
            replica == null -> Unit
            self.id !in newest && isTakenOver(replica.group, newest) -> store.drop(shard)

            else -> {
                // Whoever started the change may have died. The members try to finish it one after the other.
                val waited = runtime.now() - behindSince.getOrPut(shard) { runtime.now() }
                val rank = replica.group.members.indexOfFirst { it.id == self.id }
                if (waited > FINISH_AFTER_MS * (rank + 1)) finish(replica.group, newest)
            }
        }
    }

    private suspend fun improve(group: ShardGroup) {
        val position = Shards.position(group.shard)
        val gone = { id: NodeId -> isGone(id) || (leaving && id == self.id) }
        val target = overlay.find(position)?.nodes.orEmpty().filterNot { gone(it.id) }.take(replicas + SPARE)
        val unchanged = recommended.put(group.shard, target.map { it.id }) == target.map { it.id }
        if (!unchanged && group.members.none { gone(it.id) }) return

        // A newcomer that does not answer now would only weaken the group.
        val newcomers = target.map { it.id }.filter { it !in group && it != self.id }
        val answering = overlay.askAll(newcomers, CanHold, CAN_HOLD_LIMIT_MS).filter {
            it.message is Ok
        }.map { it.from }
        val available = target.filter { it.id !in newcomers || it.id in answering }
        val members = plan(group, available, gone) ?: return
        val wanted =
            ShardGroup(group.shard, group.epoch + 1, members.sortedBy { Ring.distance(position, it.key) })
        val next = decideNext(group, wanted) ?: return
        directory.learn(next)
        announce(next)
        finish(group, next)
    }

    private suspend fun decideNext(group: ShardGroup, wanted: ShardGroup): ShardGroup? =
        register.decideNext(group, wanted, alive = group.members.count { !isGone(it.id) })

    /**
     * Whoever proposed the next group has died or was cut off before the decision. If the proposal stayed, it could be
     * decided much later, when some of its members are long dead. So the group decides now: on this proposal if it may
     * have been accepted by a majority, and otherwise to go on with the same members.
     */
    private suspend fun settle(group: ShardGroup) {
        val next = decideNext(group, group.copy(epoch = group.epoch + 1)) ?: return
        directory.learn(next)
        announce(next)
        finish(group, next)
    }

    /** Chooses the next members. Those that are gone keep their place while nobody can replace them. */
    private fun plan(group: ShardGroup, available: List<Peer>, gone: (NodeId) -> Boolean): List<Peer>? {
        val members = GroupPlan.next(group.members, available, replicas, gone)
        val smallest = if (leaving) group.members.size - 1 else group.members.size
        if (members == null || members.size >= smallest) {
            shrinkingSince -= group.shard
            return members
        }
        val waited = runtime.now() - shrinkingSince.getOrPut(group.shard) { runtime.now() }
        return when {
            waited >= SHRINK_AFTER_MS && GroupPlan.isShrinkingUseful(group.members, members, gone) -> members
            // Whoever leaves gives up only its own place.
            leaving -> GroupPlan.next(group.members, available, replicas) { it == self.id }
            else -> null
        }
    }

    /** Steps 2 and 3 for the change from [old] to [next]. */
    private suspend fun finish(old: ShardGroup, next: ShardGroup) {
        // If the new group has itself been replaced already, then it has worked, and there is nothing left to do here.
        if (next.epoch != old.epoch + 1) return
        val answers =
            overlay.askAll(old.members.map { it.id }, Seal(old.epoch, next)) { answers ->
                val states = answers.mapNotNull { it.message as? ShardState }
                states.size >= old.majority || states.any { it.group.epoch > old.epoch }
            }
        val states = answers.mapNotNull { it.message as? ShardState }
        // Somebody who already works in the new group has everything. The others will ask for it.
        if (states.any { it.group.epoch > old.epoch } || states.size < old.majority) return
        val state = merge(next, states)
        overlay.askAll(next.members.map { it.id }, Install(state), INSTALL_LIMIT_MS)
    }

    private fun merge(next: ShardGroup, states: List<ShardState>): ShardState {
        val listings =
            states.flatMap { it.listings }.groupBy { it.listing.id }.values.map { copies -> copies.maxBy { it.ballot } }
        val waiting =
            states.flatMap { it.waiting.entries }.groupBy({ it.key }, { it.value }).mapValues { (_, waiters) ->
                // The newest ticket of every buyer, and the latest sign of life. A dead one must not start afresh.
                waiters.flatten().groupBy { it.ticket.buyer }.values.map { own ->
                    val ticket = own.maxOf { it.ticket }
                    own.filter { it.ticket == ticket }.minBy { it.silentMs }
                }
            }
        return ShardState(next, listings, waiting)
    }

    /** Gets the state of a group this node belongs to but has no copy for yet. */
    private suspend fun fetchState(group: ShardGroup): Boolean {
        val others = group.members.map { it.id }.filter { it != self.id && !isGone(it) }.shuffled(runtime.random)
        for (member in others.take(2)) {
            val state = overlay.ask(member, StateRequest(group.shard, group.epoch)) as? ShardState ?: continue
            store.install(state)
            return store[group.shard]?.group?.epoch == state.group.epoch
        }
        return false
    }

    /** True once the old copies are no longer needed because a majority of a later group has the state. */
    private suspend fun isTakenOver(old: ShardGroup, newest: ShardGroup): Boolean {
        // Only a working group can decide on a successor, so the group in between has taken over long ago.
        if (newest.epoch > old.epoch + 1) return true
        val ready =
            overlay.askAll(newest.members.map { it.id }, StateRequest(newest.shard, newest.epoch)) { answers ->
                answers.count { it.message is ShardState } >= newest.majority
            }
        return ready.count { it.message is ShardState } >= newest.majority
    }

    fun answer(): Message = if (leaving) Refused(Refusal.LEAVING) else Ok

    /** Gives all shards to others before this node stops. Returns false if it ran out of time. */
    suspend fun handOver(limitMs: Long): Boolean {
        leaving = true
        val deadline = runtime.now() + limitMs
        while (store.all.isNotEmpty() && runtime.now() < deadline) {
            round()
            delay(HAND_OVER_PAUSE_MS)
        }
        return store.all.isEmpty()
    }

    /** Compares the copies of this node with the ones of a random fellow member, and both send what the other lacks. */
    suspend fun compareCopies() {
        val fellows = store.all.flatMap { it.group.members }.map { it.id }.distinct().filter {
            it != self.id &&
                !isGone(it)
        }
        val fellow = fellows.sorted().randomOrNull(runtime.random) ?: return
        val reply = overlay.ask(fellow, store.digests(fellow)) as? SyncReply ?: return
        store.compare(fellow, reply)
    }

    companion object {
        const val ROUND_MS = 1_000L
        private const val FINISH_AFTER_MS = 1_500L
        private const val SHRINK_AFTER_MS = 30_000L
        private const val INSTALL_LIMIT_MS = 2_500L
        private const val CAN_HOLD_LIMIT_MS = 2_000L
        private const val EMPTY_LEASE_MS = 60_000L
        private const val HAND_OVER_PAUSE_MS = 250L

        /** Nodes considered beyond the necessary ones, in case some of those do not answer. */
        private const val SPARE = 2
    }
}
