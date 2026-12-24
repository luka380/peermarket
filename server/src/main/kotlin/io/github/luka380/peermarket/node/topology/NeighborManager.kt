package io.github.luka380.peermarket.node.topology

import io.github.luka380.peermarket.node.log.MarketLogger
import io.github.luka380.peermarket.shared.id.NodeId

class NeighborManager(
    private val selfId: NodeId,
    private val table: FingerTable,
    private val maxNeighbors: () -> Int,
) {
    private var lastEmitted: List<NodeId> = emptyList()

    /** Optional gate: when `false` for an incoming peer, the observation is
     *  ignored. Used to enforce a latency blacklist so a peer that was just
     *  evicted for being too slow doesn't get re-added by the next gossip. */
    @Volatile
    var acceptPeer: (FingerTable.Peer) -> Boolean = { true }

    fun observe(peer: FingerTable.Peer) {
        if (!acceptPeer(peer)) return
        table.upsert(peer)
        evictIfNeeded()
        emitIfChanged()
    }

    fun forget(id: NodeId) {
        table.remove(id)
        emitIfChanged()
    }

    private fun evictIfNeeded() {
        val ns = table.neighbors()
        val cap = maxNeighbors()
        if (ns.size <= cap) return
        val sorted = ns.sortedBy { RingKey.forwardDistance(table.self.ringKey, it.ringKey) }
        sorted.drop(cap).forEach { table.remove(it.nodeId) }
    }

    private fun emitIfChanged() {
        val current = table.neighbors().map { it.nodeId }.sortedBy { it.value }
        if (current == lastEmitted) return
        lastEmitted = current
        MarketLogger.neighbors(selfId, current)
    }
}
