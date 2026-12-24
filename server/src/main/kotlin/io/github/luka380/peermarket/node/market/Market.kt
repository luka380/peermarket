package io.github.luka380.peermarket.node.market

import io.github.luka380.peermarket.node.NodeRuntime
import io.github.luka380.peermarket.node.log.EventLog
import io.github.luka380.peermarket.node.mutex.FairMutex
import io.github.luka380.peermarket.node.shard.Attempt
import io.github.luka380.peermarket.node.shard.Change
import io.github.luka380.peermarket.node.shard.ListingRegister
import io.github.luka380.peermarket.node.shard.Outcome
import io.github.luka380.peermarket.node.shard.ShardDirectory
import io.github.luka380.peermarket.shared.ItemId
import io.github.luka380.peermarket.shared.LamportClock
import io.github.luka380.peermarket.shared.Listing
import io.github.luka380.peermarket.shared.Peer
import io.github.luka380.peermarket.shared.Purchase
import io.github.luka380.peermarket.shared.Ticket
import kotlinx.coroutines.delay

/** Selling and buying. */
class Market(
    private val self: Peer,
    private val runtime: NodeRuntime,
    private val clock: LamportClock,
    private val register: ListingRegister,
    private val directory: ShardDirectory,
    private val mutex: FairMutex,
    private val log: EventLog,
    /** Whether this node knows no other node. */
    private val isAlone: () -> Boolean,
    private val onListed: (ItemId) -> Unit,
) {
    private sealed interface Sale {
        data class Bought(val remaining: Int) : Sale

        data class Refused(val reason: String) : Sale

        /** The purchase was sent long ago, and the listing no longer remembers whether it was applied. */
        data object Forgotten : Sale
    }

    /** Listings that belong to this node, unless somebody has taken them over in the meantime. */
    val owned = LinkedHashSet<ItemId>()

    private enum class Listed { YES, ID_TAKEN }

    /**
     * Offers [quantity] pieces. If the result is unclear, [onUnknown] is called and the node keeps trying to find out.
     */
    suspend fun list(item: ItemId, name: String, quantity: Int, onUnknown: () -> Unit = {}) {
        val listing = Listing(item, name, quantity, 0, self, origin = "${self.id}/${clock.tick()}")
        waitForSecondCopy(item)
        val outcome =
            settle(item, onUnknown = {
                log.listUnknown(item)
                onUnknown()
            }) { current ->
                when (current?.origin) {
                    null -> Change(listing, Listed.YES)
                    listing.origin -> Change(current, Listed.YES)
                    else -> Change(current, Listed.ID_TAKEN)
                }
            }
        when (outcome) {
            is Outcome.Done -> {
                if (outcome.value == Listed.YES) {
                    log.listed(item, name, quantity)
                    if (hasOneCopy(item)) log.node("$item has no second copy until more nodes join")
                    owned += item
                    onListed(item)
                } else {
                    log.listFailed(item, outcome.value.name)
                }
            }

            is Outcome.NotDone -> log.listFailed(item, outcome.reason)
            Outcome.Unknown -> Unit
        }
    }

    /** The first nodes of a network need some seconds to share its shards. Until then, one death could lose a listing. */
    private suspend fun waitForSecondCopy(item: ItemId) {
        val deadline = runtime.now() + LIMIT_MS
        while (hasOneCopy(item) && !isAlone() && runtime.now() < deadline) delay(SECOND_COPY_CHECK_MS)
    }

    private fun hasOneCopy(item: ItemId): Boolean = directory[item]?.members?.size == 1

    /**
     * Buys [quantity] pieces as the only buyer of this listing at that time. A purchase whose result is unclear keeps
     * its turn and is neither reported as a success nor as a failure, until a majority of the replicas has settled it.
     */
    suspend fun buy(item: ItemId, quantity: Int, onUnknown: () -> Unit = {}) {
        val ticket = Ticket(clock.tick(), self.id)
        log.mutexRequest(item)
        if (!mutex.enter(item, ticket, PATIENCE_MS)) {
            mutex.leave(item)
            log.mutexAbandoned(item, "NO_MAJORITY")
            return
        }
        log.mutexAcquired()
        val attempt = Attempt()
        val outcome =
            settle(item, attempt, onUnknown = {
                log.buyUnknown(item, quantity)
                onUnknown()
            }) { sell(it, ticket, quantity, attempt) }
        when (outcome) {
            is Outcome.Done -> {
                when (val sale = outcome.value) {
                    is Sale.Bought -> log.buySuccess(item, quantity, sale.remaining)
                    is Sale.Refused -> log.buyFailed(item, sale.reason)
                    is Sale.Forgotten -> log.buyUnknown(item, quantity)
                }
            }

            is Outcome.NotDone -> log.buyFailed(item, outcome.reason)
            Outcome.Unknown -> Unit
        }
        log.mutexReleased()
        mutex.leave(item)
    }

    enum class Handover {
        /** This node has become the owner. */
        TAKEN,

        /** The listing belongs to somebody else, or did belong to this node before. */
        NOT_NEEDED,

        /** Not enough replicas could be reached. If the attempt was sent, it may still happen. */
        OPEN,
    }

    /** Becomes the owner of [item] if it belongs to [previous]. An unclear [attempt] can be continued with it later. */
    suspend fun takeOver(item: ItemId, previous: Peer, attempt: Attempt): Handover {
        val outcome =
            register.update(item, TAKEOVER_LIMIT_MS, attempt) { current ->
                when {
                    current?.owner?.id == previous.id -> Change(current.copy(owner = self), Handover.TAKEN)

                    // An earlier attempt has worked after all.
                    attempt.sent && current?.owner?.id == self.id -> Change(current, Handover.TAKEN)

                    else -> Change(current, Handover.NOT_NEEDED)
                }
            }
        val result = (outcome as? Outcome.Done)?.value ?: Handover.OPEN
        if (result == Handover.TAKEN) owned += item
        return result
    }

    /** What a purchase does to a listing. Called again for repeated attempts, so it first looks for an earlier one. */
    private fun sell(listing: Listing?, ticket: Ticket, quantity: Int, attempt: Attempt): Change<Sale> {
        if (listing == null) return Change(null, Sale.Refused("NOT_FOUND"))
        val earlier = listing.purchases[self.id]
        if (earlier?.time == ticket.time) return Change(listing, Sale.Bought(earlier.remaining))
        if (attempt.sent && listing.forgottenUpTo >= ticket.time) return Change(listing, Sale.Forgotten)
        if (listing.remaining < quantity) return Change(listing, Sale.Refused("OUT_OF_STOCK"))
        val remaining = listing.remaining - quantity
        val sold =
            listing.copy(
                remaining = remaining,
                sold = listing.sold + quantity,
                purchases = listing.purchases + (self.id to Purchase(ticket.time, quantity, remaining)),
            )
        return Change(sold, Sale.Bought(remaining))
    }

    /** Repeats a change until it is known whether it has happened. */
    private suspend fun <R> settle(
        item: ItemId,
        attempt: Attempt = Attempt(),
        onUnknown: () -> Unit,
        change: (Listing?) -> Change<R>,
    ): Outcome<R> {
        var reported = false
        while (true) {
            val outcome = register.update(item, LIMIT_MS, attempt, change)
            if (outcome != Outcome.Unknown) return outcome
            if (!reported) onUnknown()
            reported = true
            delay(SETTLE_PAUSE_MS)
        }
    }

    companion object {
        private const val LIMIT_MS = 15_000L
        private const val TAKEOVER_LIMIT_MS = 5_000L
        private const val PATIENCE_MS = 30_000L
        private const val SECOND_COPY_CHECK_MS = 100L
        private const val SETTLE_PAUSE_MS = 1_000L
    }
}
