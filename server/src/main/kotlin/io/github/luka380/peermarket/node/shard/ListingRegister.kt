package io.github.luka380.peermarket.node.shard

import io.github.luka380.peermarket.node.NodeRuntime
import io.github.luka380.peermarket.node.topology.Overlay
import io.github.luka380.peermarket.shared.Ballot
import io.github.luka380.peermarket.shared.ItemId
import io.github.luka380.peermarket.shared.Listing
import io.github.luka380.peermarket.shared.NodeId
import io.github.luka380.peermarket.shared.ShardGroup
import io.github.luka380.peermarket.shared.Shards
import io.github.luka380.peermarket.shared.protocol.Accept
import io.github.luka380.peermarket.shared.protocol.GroupAccept
import io.github.luka380.peermarket.shared.protocol.GroupPrepare
import io.github.luka380.peermarket.shared.protocol.GroupPromise
import io.github.luka380.peermarket.shared.protocol.Message
import io.github.luka380.peermarket.shared.protocol.Ok
import io.github.luka380.peermarket.shared.protocol.Prepare
import io.github.luka380.peermarket.shared.protocol.Promise
import io.github.luka380.peermarket.shared.protocol.Refusal
import io.github.luka380.peermarket.shared.protocol.Refused
import io.github.luka380.peermarket.shared.protocol.StoredListing
import kotlinx.coroutines.delay

/** What should become of a listing. A [listing] equal to the current one means that nothing has to change. */
class Change<out R>(val listing: Listing?, val result: R)

/** Remembers over several calls of [ListingRegister.update] whether a change has ever been sent. */
class Attempt {
    var sent = false
        internal set
}

sealed interface Outcome<out R> {
    /** A majority has stored the change, or confirmed the value on which [value] is based. */
    data class Done<R>(val value: R) : Outcome<R>

    /** Nothing was changed, and nothing will be. */
    data class NotDone(val reason: String) : Outcome<Nothing>

    /** The change was sent but not confirmed. It may have happened, or may still happen. */
    data object Unknown : Outcome<Nothing>
}

/**
 * Changes listings so that all nodes see the changes in one order, even if messages are lost and nodes die or are cut
 * off. This is Paxos without a log (known as CASPaxos): read the newest value from a majority while blocking older
 * attempts, compute the new value, and store it at a majority. Two majorities share a member, so no confirmed change
 * can be overlooked, and a part of the network without a majority cannot change anything.
 */
class ListingRegister(
    private val self: NodeId,
    private val runtime: NodeRuntime,
    private val overlay: Overlay,
    private val directory: ShardDirectory,
) {
    private var lastRound = 0L

    /**
     * Applies [change] to the current value. It is called again when an attempt fails, so it must recognise its own
     * earlier work.
     */
    suspend fun <R> update(
        item: ItemId,
        limitMs: Long,
        attempt: Attempt = Attempt(),
        change: (Listing?) -> Change<R>,
    ): Outcome<R> {
        val shard = Shards.of(item)
        val deadline = runtime.now() + limitMs
        var reason = "NO_MAJORITY"
        var tries = 0
        while (runtime.now() < deadline) {
            if (tries++ > 0) delay(runtime.random.nextLong(PAUSE_MS * minOf(tries, 5)) + 1)
            val group = directory[shard] ?: continue
            val ballot = Ballot(group.epoch, ++lastRound, self)

            val answers = ask(group, Prepare(shard, item, ballot))
            val promises = answers.filterIsInstance<Promise>()
            if (promises.size < group.majority) {
                if (answers.any { it is Refused && it.reason == Refusal.SHARD_FULL }) reason = "SHARD_FULL"
                continue
            }
            val newest = promises.mapNotNull { it.accepted }.maxByOrNull { it.ballot }
            val current = newest?.listing
            val planned = change(current)
            val unchanged = planned.listing == current
            // If a majority already has this very version, it needs no second round to be certain. But a change sent in
            // an earlier attempt could still surface, unless the second round overrules it.
            val stored = promises.count { it.accepted?.ballot == newest?.ballot }
            if (unchanged && !attempt.sent && stored >= group.majority) {
                return Outcome.Done(planned.result)
            }
            val next = planned.listing?.let { if (unchanged) it else it.withoutKnownResults(promises) } ?: continue
            if (!unchanged) attempt.sent = true
            val accepted = ask(group, Accept(shard, StoredListing(ballot, next))).count { it is Ok }
            if (accepted >= group.majority) return Outcome.Done(planned.result)
        }
        return if (attempt.sent) Outcome.Unknown else Outcome.NotDone(reason)
    }

    /** Stores the current value once more, under a new ballot, so that all replicas accept it. */
    suspend fun rewrite(item: ItemId) {
        update(item, REWRITE_LIMIT_MS, Attempt().also { it.sent = true }) { Change(it, Unit) }
    }

    /**
     * Lets the members of [group], of which so many are [alive], agree on the group that follows it. Returns the decision,
     * which may be another one.
     */
    suspend fun decideNext(group: ShardGroup, wanted: ShardGroup, alive: Int): ShardGroup? {
        val ballot = Ballot(group.epoch, ++lastRound, self)
        // If a majority has accepted nothing so far, then no earlier proposal can have been decided.
        val free = { answers: List<Message> -> answers.count { it is GroupPromise && it.group == null } }
        val promises =
            ask(group, GroupPrepare(group.shard, ballot)) { answers ->
                free(answers) >= group.majority || answers.size >= maxOf(alive, group.majority)
            }.filterIsInstance<GroupPromise>()
        if (promises.size < group.majority) return null
        val earlier = promises.filter { it.group != null }.maxByOrNull { it.ballot ?: Ballot.ZERO }?.group
        val next = if (earlier == null || free(promises) >= group.majority) wanted else earlier
        val accepted = ask(group, GroupAccept(ballot, next)).count { it is Ok }
        return next.takeIf { accepted >= group.majority }
    }

    /** Asks all members until there is [enough], which usually is a majority, or so many refuse that it cannot be. */
    private suspend fun ask(
        group: ShardGroup,
        request: Message,
        enough: (List<Message>) -> Boolean = { answers -> answers.count { it !is Refused } >= group.majority },
    ): List<Message> {
        val answers =
            overlay.askAll(group.members.map { it.id }, request) { answers ->
                val refused = answers.count { it.message is Refused }
                refused > group.members.size - group.majority || enough(answers.map { it.message })
            }.map { it.message }
        for (refusal in answers.filterIsInstance<Refused>()) {
            refusal.group?.let(directory::learn)
            refusal.promised?.let { lastRound = maxOf(lastRound, it.round) }
        }
        return answers
    }

    /** Results that their buyers already know are dropped, so a listing does not grow with every sale. */
    private fun Listing.withoutKnownResults(promises: List<Promise>): Listing {
        val informed = HashMap<NodeId, Long>()
        for (promise in promises) promise.informed.forEach { (buyer, time) -> informed.merge(buyer, time, ::maxOf) }
        val open = purchases.filter { (buyer, purchase) -> buyer == self || purchase.time > (informed[buyer] ?: -1) }
        val surplus = open.entries.filter { it.key != self }.sortedBy { it.value.time }.dropLast(MAX_OPEN_RESULTS)
        return copy(
            purchases = open - surplus.map { it.key }.toSet(),
            forgottenUpTo = maxOf(forgottenUpTo, surplus.maxOfOrNull { it.value.time } ?: 0),
        )
    }

    private companion object {
        const val PAUSE_MS = 60L
        const val REWRITE_LIMIT_MS = 3_000L
        const val MAX_OPEN_RESULTS = 200
    }
}
