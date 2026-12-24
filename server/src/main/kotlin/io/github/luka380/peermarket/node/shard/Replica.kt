package io.github.luka380.peermarket.node.shard

import io.github.luka380.peermarket.shared.Ballot
import io.github.luka380.peermarket.shared.ItemId
import io.github.luka380.peermarket.shared.Limits
import io.github.luka380.peermarket.shared.NodeId
import io.github.luka380.peermarket.shared.ShardGroup
import io.github.luka380.peermarket.shared.Ticket
import io.github.luka380.peermarket.shared.protocol.Accept
import io.github.luka380.peermarket.shared.protocol.Digest
import io.github.luka380.peermarket.shared.protocol.GroupAccept
import io.github.luka380.peermarket.shared.protocol.GroupPrepare
import io.github.luka380.peermarket.shared.protocol.GroupPromise
import io.github.luka380.peermarket.shared.protocol.LockAnnounce
import io.github.luka380.peermarket.shared.protocol.LockLeave
import io.github.luka380.peermarket.shared.protocol.LockWaiting
import io.github.luka380.peermarket.shared.protocol.Message
import io.github.luka380.peermarket.shared.protocol.Ok
import io.github.luka380.peermarket.shared.protocol.Prepare
import io.github.luka380.peermarket.shared.protocol.Promise
import io.github.luka380.peermarket.shared.protocol.Refusal
import io.github.luka380.peermarket.shared.protocol.Refused
import io.github.luka380.peermarket.shared.protocol.ShardState
import io.github.luka380.peermarket.shared.protocol.StoredListing
import io.github.luka380.peermarket.shared.protocol.Waiter

/**
 * One member's copy of a shard. It keeps two promises on which everything else rests: it never accepts a change that is
 * older than one it has promised to respect, and once sealed it accepts nothing at all.
 */
class Replica(state: ShardState, private val now: () -> Long) {
    private class Slot(var promised: Ballot) {
        var stored: StoredListing? = null

        /** Buyers that know the results of their purchases up to a time, so those need not be remembered. */
        val informed = HashMap<NodeId, Long>()
        var touched = 0L
    }

    private class Waiting(val ticket: Ticket, var seen: Long)

    val group: ShardGroup = state.group
    private val slots = HashMap<ItemId, Slot>()
    private val waiting = HashMap<ItemId, HashMap<NodeId, Waiting>>()

    /** The newest promise of any slot that was removed because its listing does not exist. */
    private var floor = Ballot.ZERO
    private var groupPromised = Ballot.ZERO
    private var groupAccepted: GroupAccept? = null

    /** Since when this member has accepted a next group. Usually it hears the decision right after that. */
    var undecidedSince: Long? = null
        private set

    var sealed = false
        private set

    init {
        state.listings.forEach(::store)
        for ((item, waiters) in state.waiting) waiters.forEach { register(item, it.ticket, now() - it.silentMs) }
    }

    val listings: List<StoredListing> get() = slots.values.mapNotNull { it.stored }

    // ---- Changes of a listing ----

    fun prepare(request: Prepare): Message {
        if (sealed || request.ballot.epoch != group.epoch) return otherGroup()
        val slot = slots[request.item] ?: Slot(floor)
        if (slot.stored == null && slots.size >= Limits.MAX_ITEMS_PER_SHARD) return Refused(Refusal.SHARD_FULL)
        if (request.ballot < slot.promised) return Refused(Refusal.OLDER_BALLOT, slot.promised)
        slots[request.item] = slot
        slot.promised = request.ballot
        slot.touched = now()
        val buyers = slot.stored?.listing?.purchases?.keys.orEmpty()
        return Promise(slot.stored, slot.informed.filterKeys { it in buyers })
    }

    fun accept(request: Accept): Message {
        if (sealed || request.value.ballot.epoch != group.epoch) return otherGroup()
        return if (store(
                request.value,
            )
        ) {
            Ok
        } else {
            Refused(Refusal.OLDER_BALLOT, slots[request.value.listing.id]?.promised)
        }
    }

    /**
     * Takes over a value that another member has accepted. This is the same as receiving the original request late, so
     * the same rule applies: returns false if a newer promise forbids it, although this copy is out of date.
     */
    fun repair(value: StoredListing): Boolean {
        val own = slots[value.listing.id]?.stored
        return sealed || (own != null && own.ballot >= value.ballot) || store(value)
    }

    private fun store(value: StoredListing): Boolean {
        val slot = slots.getOrPut(value.listing.id) { Slot(floor) }
        if (value.ballot < slot.promised) return false
        slot.promised = value.ballot
        slot.stored = value
        slot.touched = now()
        slot.informed.keys.retainAll(value.listing.purchases.keys)
        return true
    }

    fun stored(item: ItemId): StoredListing? = slots[item]?.stored

    fun versions(): Map<ItemId, Ballot> =
        slots.entries.mapNotNull { (item, slot) -> slot.stored?.let { item to it.ballot } }.toMap()

    fun digest(): Digest = Digest(group.epoch, versions().hashCode())

    // ---- The next group ----

    fun prepareGroup(request: GroupPrepare): Message {
        if (request.ballot.epoch != group.epoch) return otherGroup()
        if (request.ballot < groupPromised) return Refused(Refusal.OLDER_BALLOT, groupPromised)
        groupPromised = request.ballot
        return GroupPromise(groupAccepted?.ballot, groupAccepted?.next)
    }

    fun acceptGroup(request: GroupAccept): Message {
        if (request.ballot.epoch != group.epoch) return otherGroup()
        if (request.ballot < groupPromised) return Refused(Refusal.OLDER_BALLOT, groupPromised)
        groupPromised = request.ballot
        groupAccepted = request
        undecidedSince = now()
        return Ok
    }

    fun seal(): ShardState {
        sealed = true
        return state()
    }

    fun state() =
        ShardState(
            group,
            listings,
            waiting.mapValues { (_, buyers) -> buyers.values.map { Waiter(it.ticket, now() - it.seen) } },
        )

    // ---- Buyers that wait for a listing ----

    /** Notes that a buyer waits, and names all others that do. */
    fun announce(request: LockAnnounce, leaseMs: Long): Message {
        if (sealed || request.epoch != group.epoch) return otherGroup()
        register(request.item, request.ticket, now())
        val buyers = waiting.getValue(request.item)
        buyers.values.removeIf { it.seen < now() - leaseMs }
        return LockWaiting(buyers.values.map { it.ticket }.filter { it != request.ticket })
    }

    fun leave(request: LockLeave) {
        val buyers = waiting[request.item]
        if (buyers != null) {
            if (buyers[request.ticket.buyer]?.ticket == request.ticket) buyers -= request.ticket.buyer
            if (buyers.isEmpty()) waiting -= request.item
        }
        slots[request.item]?.let { slot ->
            if (request.ticket.buyer in slot.stored?.listing?.purchases.orEmpty()) {
                slot.informed.merge(request.ticket.buyer, request.ticket.time, ::maxOf)
            }
        }
    }

    private fun register(item: ItemId, ticket: Ticket, seen: Long) {
        val buyers = waiting.getOrPut(item) { HashMap() }
        val known = buyers[ticket.buyer]
        if (known == null || known.ticket <= ticket) buyers[ticket.buyer] = Waiting(ticket, seen)
    }

    /** Removes what questions about listings that do not exist have left behind. */
    fun tidy(leaseMs: Long) {
        val old = now() - EMPTY_SLOT_MS
        val empty = slots.filterValues { it.stored == null && it.touched < old }
        empty.values.forEach { floor = maxOf(floor, it.promised) }
        slots -= empty.keys
        waiting.values.forEach { buyers -> buyers.values.removeIf { it.seen < now() - leaseMs } }
        waiting.values.removeIf { it.isEmpty() }
    }

    private fun otherGroup() = Refused(Refusal.OTHER_GROUP)

    private companion object {
        const val EMPTY_SLOT_MS = 60_000L
    }
}
