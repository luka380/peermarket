package io.github.luka380.peermarket.node.market

import io.github.luka380.peermarket.node.failure.FailureDetector
import io.github.luka380.peermarket.node.log.EventLog
import io.github.luka380.peermarket.node.shard.GroupKeeper
import io.github.luka380.peermarket.node.shard.ReplicaStore
import io.github.luka380.peermarket.shared.ItemId
import io.github.luka380.peermarket.shared.NodeId
import io.github.luka380.peermarket.shared.Peer

/** The first node of a replica group watches the sellers of its listings and continues to sell for those that die. */
class Takeover(
    private val self: Peer,
    private val store: ReplicaStore,
    private val keeper: GroupKeeper,
    private val detector: () -> FailureDetector,
    private val market: Market,
    private val log: EventLog,
) {
    /** The sellers whose death would concern this node. */
    fun watchedOwners(): List<Peer> = listingsInCharge().map { it.owner }.distinctBy { it.id }

    suspend fun round() {
        val orphans = listingsInCharge().filter { detector().isDead(it.owner.id) }.groupBy({ it.owner }, { it.id })
        for ((owner, items) in orphans) announce(owner.id, market.takeOver(items.sorted(), owner))
    }

    /** A seller that stops in an orderly way asks this node to continue. Returns true once that is done for all. */
    suspend fun accept(from: Peer, items: List<ItemId>): Boolean {
        val open = items.filter { store.listing(it)?.owner?.id != self.id }
        val taken = market.takeOver(open, from)
        announce(from.id, taken)
        return taken.size == open.size
    }

    private fun announce(owner: NodeId, items: List<ItemId>) {
        if (items.isNotEmpty()) log.backupTakeover(owner, items)
    }

    private fun listingsInCharge() =
        store.all.filter { !it.sealed && keeper.isInCharge(it.group) }
            .flatMap { it.listings }.map { it.listing }.filter { it.owner.id != self.id }

    companion object {
        const val ROUND_MS = 1_000L
    }
}
