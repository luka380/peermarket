package io.github.luka380.peermarket.node.shard

import io.github.luka380.peermarket.node.NodeRuntime
import io.github.luka380.peermarket.node.config.Settings
import io.github.luka380.peermarket.shared.ItemId
import io.github.luka380.peermarket.shared.Limits
import io.github.luka380.peermarket.shared.Listing
import io.github.luka380.peermarket.shared.NodeId
import io.github.luka380.peermarket.shared.Peer
import io.github.luka380.peermarket.shared.ShardGroup
import io.github.luka380.peermarket.shared.Shards
import io.github.luka380.peermarket.shared.protocol.Accept
import io.github.luka380.peermarket.shared.protocol.GroupAccept
import io.github.luka380.peermarket.shared.protocol.GroupPrepare
import io.github.luka380.peermarket.shared.protocol.Install
import io.github.luka380.peermarket.shared.protocol.LockAnnounce
import io.github.luka380.peermarket.shared.protocol.LockLeave
import io.github.luka380.peermarket.shared.protocol.Message
import io.github.luka380.peermarket.shared.protocol.Ok
import io.github.luka380.peermarket.shared.protocol.Prepare
import io.github.luka380.peermarket.shared.protocol.Refusal
import io.github.luka380.peermarket.shared.protocol.Refused
import io.github.luka380.peermarket.shared.protocol.Repair
import io.github.luka380.peermarket.shared.protocol.Seal
import io.github.luka380.peermarket.shared.protocol.Search
import io.github.luka380.peermarket.shared.protocol.SearchReply
import io.github.luka380.peermarket.shared.protocol.ShardState
import io.github.luka380.peermarket.shared.protocol.StateRequest
import io.github.luka380.peermarket.shared.protocol.Sync
import io.github.luka380.peermarket.shared.protocol.SyncReply

/** The shards of which this node is a member, and its answers to what the others ask about them. */
class ReplicaStore(
    private val self: Peer,
    private val runtime: NodeRuntime,
    private val settings: Settings,
    private val directory: ShardDirectory,
    private val tell: (NodeId, Message) -> Unit,
) {
    private val replicas = HashMap<Int, Replica>()

    val all: Collection<Replica> get() = replicas.values

    operator fun get(shard: Int): Replica? = replicas[shard]

    /** Creates all shards of a new network, with this node as their only member. */
    fun found() {
        for (shard in 0 until Shards.COUNT) install(ShardState(ShardGroup(shard, 1, listOf(self)), emptyList()))
    }

    /**
     * Becomes a working member of a group, unless this node already is one, or belongs to a newer group. An older copy
     * is discarded: the state contains everything that was ever confirmed.
     */
    fun install(state: ShardState) {
        val group = state.group
        directory.learn(group)
        if (self.id in group && group.epoch > (replicas[group.shard]?.group?.epoch ?: 0)) {
            replicas[group.shard] = Replica(state, runtime.now)
        }
    }

    /** This node's copy of a listing, which may be slightly out of date. */
    fun listing(item: ItemId): Listing? = replicas[Shards.of(item)]?.stored(item)?.listing

    fun drop(shard: Int) {
        replicas -= shard
    }

    fun answer(request: Prepare): Message = work(request.shard) { it.prepare(request) }

    fun answer(request: Accept): Message = work(request.shard) { it.accept(request) }

    fun answer(request: GroupPrepare): Message = work(request.shard) { it.prepareGroup(request) }

    fun answer(request: GroupAccept): Message = work(request.next.shard) { it.acceptGroup(request) }

    fun answer(request: LockAnnounce): Message = work(request.shard) { it.announce(request, settings.strongFailMs) }

    fun answer(request: LockLeave): Message {
        replicas[request.shard]?.leave(request)
        return Ok
    }

    fun answer(request: Install): Message {
        install(request.state)
        val epoch = replicas[request.state.group.shard]?.group?.epoch ?: 0
        return if (epoch >= request.state.group.epoch) Ok else refusal(request.state.group.shard, Refusal.NOT_READY)
    }

    fun answer(request: Seal): Message {
        val shard = request.next.shard
        directory.learn(request.next)
        val replica = replicas[shard]
        return when (replica?.group?.epoch) {
            request.epoch -> replica.seal()
            else -> stateFrom(shard, request.epoch + 1)
        }
    }

    fun answer(request: StateRequest): Message = stateFrom(request.shard, request.epoch)

    /** The state of the group with [epoch] or a newer one. */
    private fun stateFrom(shard: Int, epoch: Long): Message =
        replicas[shard]?.takeIf { it.group.epoch >= epoch }?.state() ?: refusal(shard, Refusal.NOT_READY)

    // ---- Repair of copies that have missed something ----

    fun digests(member: NodeId) =
        Sync(replicas.filterValues { !it.sealed && member in it.group }.mapValues { it.value.digest() })

    fun answer(request: Sync): SyncReply =
        SyncReply(
            request.digests
                .filter { (shard, theirs) ->
                    val mine = replicas[shard]?.takeIf { it.group.epoch == theirs.epoch }?.digest()
                    mine != null && mine != theirs
                }.mapValues { replicas.getValue(it.key).versions() },
        )

    /** Sends [member] what it lacks according to its [reply], and asks for what this node lacks. */
    fun compare(member: NodeId, reply: SyncReply) {
        for ((shard, theirs) in reply.versions) {
            val replica = replicas[shard] ?: continue
            val newer = replica.listings.filter {
                theirs[it.listing.id].let { other ->
                    other == null ||
                        other < it.ballot
                }
            }
            val mine = replica.versions()
            val wanted = theirs.filter { (item, ballot) -> mine[item].let { it == null || it < ballot } }.keys.toList()
            if (newer.isNotEmpty() || wanted.isNotEmpty()) {
                tell(member, Repair(shard, replica.group.epoch, newer, wanted))
            }
        }
    }

    /** Takes over what it may, and returns the listings for which that was not possible. */
    fun answer(from: NodeId, request: Repair): List<ItemId> {
        val replica = replicas[request.shard]?.takeIf { it.group.epoch == request.epoch } ?: return emptyList()
        val refused = request.listings.filterNot(replica::repair).map { it.listing.id }
        val wanted = request.wanted.mapNotNull(replica::stored)
        if (wanted.isNotEmpty()) tell(from, Repair(request.shard, request.epoch, wanted, emptyList()))
        return refused
    }

    // ---- Search ----

    fun answer(request: Search): SearchReply {
        val working = replicas.filterValues { !it.sealed }
        val matches =
            working.values.flatMap { it.listings }.filter { it.listing.name.contains(request.text, ignoreCase = true) }
        return SearchReply(
            working.mapValues { it.value.group.epoch },
            matches.sortedBy { it.listing.id }.take(Limits.MAX_SEARCH_RESULTS),
            truncated = matches.size > Limits.MAX_SEARCH_RESULTS,
        )
    }

    private fun work(shard: Int, action: (Replica) -> Message): Message {
        val answer = replicas[shard]?.let(action) ?: return refusal(shard, Refusal.NOT_READY)
        return if (answer is Refused && answer.reason == Refusal.OTHER_GROUP) refusal(shard, answer.reason) else answer
    }

    /** Tells the asker about the newest group, so it can ask that one. */
    private fun refusal(shard: Int, reason: Refusal) = Refused(reason, group = directory[shard])
}
