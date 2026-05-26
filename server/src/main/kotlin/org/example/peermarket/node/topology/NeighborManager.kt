package org.example.peermarket.node.topology

import org.example.peermarket.node.log.MarketLogger
import org.example.peermarket.shared.id.NodeId

class NeighborManager(
    private val selfId: NodeId,
    private val table: FingerTable,
    private val maxNeighbors: Int,
) {
    private var lastEmitted: List<NodeId> = emptyList()

    fun observe(peer: FingerTable.Peer) {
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
        if (ns.size <= maxNeighbors) return
        val sorted = ns.sortedBy { RingKey.forwardDistance(table.self.ringKey, it.ringKey) }
        sorted.drop(maxNeighbors).forEach { table.remove(it.nodeId) }
    }

    private fun emitIfChanged() {
        val current = table.neighbors().map { it.nodeId }.sortedBy { it.value }
        if (current == lastEmitted) return
        lastEmitted = current
        MarketLogger.neighbors(selfId, current)
    }
}
