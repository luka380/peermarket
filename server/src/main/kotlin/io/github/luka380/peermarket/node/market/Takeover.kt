package io.github.luka380.peermarket.node.market

import io.github.luka380.peermarket.node.failure.FailureDetector
import io.github.luka380.peermarket.node.log.EventLog
import io.github.luka380.peermarket.node.shard.Attempt
import io.github.luka380.peermarket.node.shard.GroupKeeper
import io.github.luka380.peermarket.node.shard.ReplicaStore
import io.github.luka380.peermarket.shared.ItemId
import io.github.luka380.peermarket.shared.Peer
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope

/** The first node of a replica group watches the sellers of its listings and continues to sell for those that die. */
class Takeover(
    private val self: Peer,
    private val store: ReplicaStore,
    private val keeper: GroupKeeper,
    private val detector: () -> FailureDetector,
    private val market: Market,
    private val log: EventLog,
) {
    private class Unclear(val previous: Peer, val attempt: Attempt)

    private val inWork = HashSet<ItemId>()

    /** Attempts of which it is not known yet whether they have worked. They are repeated until that is certain. */
    private val unclear = HashMap<ItemId, Unclear>()

    /** The sellers whose death would concern this node. */
    fun watchedOwners(): List<Peer> = listingsInCharge().map { it.owner }.distinctBy { it.id }

    suspend fun round() {
        val orphans = listingsInCharge().filter { detector().isDead(it.owner.id) }.groupBy({ it.owner }, { it.id })
        val open = unclear.entries.groupBy({ it.value.previous }, { it.key })
        for (owner in orphans.keys + open.keys) {
            val items = (orphans[owner].orEmpty() + open[owner].orEmpty()).distinct().sorted()
            for (part in items.chunked(AT_ONCE)) takeOver(owner, part)
        }
    }

    /** An owner that stops in an orderly way asks this node to continue. Returns the listings it no longer has. */
    suspend fun accept(owner: Peer, items: List<ItemId>): List<ItemId> = takeOver(owner, items)

    private suspend fun takeOver(owner: Peer, items: List<ItemId>): List<ItemId> {
        // Two attempts for the same listing would only be in each other's way.
        val free = items.filter(inWork::add)
        try {
            val results = coroutineScope { free.map { async { it to takeOver(owner, it) } }.awaitAll() }
            val taken = results.filter { it.second == Market.Handover.TAKEN }.map { it.first }
            if (taken.isNotEmpty()) log.backupTakeover(owner.id, taken)
            return results.filter { it.second != Market.Handover.OPEN }.map { it.first }
        } finally {
            inWork -= free.toSet()
        }
    }

    private suspend fun takeOver(owner: Peer, item: ItemId): Market.Handover {
        val attempt = unclear.remove(item)?.takeIf { it.previous.id == owner.id } ?: Unclear(owner, Attempt())
        val result = market.takeOver(item, owner, attempt.attempt)
        if (result == Market.Handover.OPEN && attempt.attempt.sent) unclear[item] = attempt
        return result
    }

    private fun listingsInCharge() =
        store.all.filter { !it.sealed && keeper.isInCharge(it.group) }
            .flatMap { it.listings }.map { it.listing }.filter { it.owner.id != self.id }

    companion object {
        const val ROUND_MS = 1_000L
        private const val AT_ONCE = 50
    }
}
