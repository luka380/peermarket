package io.github.luka380.peermarket.node.failure

import io.github.luka380.peermarket.shared.id.NodeId
import java.util.concurrent.ConcurrentHashMap

class FailureTracker(private val clockNanos: () -> Long = System::nanoTime) {
    private val lastSeenNanos = ConcurrentHashMap<NodeId, Long>()

    fun recordSeen(node: NodeId) { lastSeenNanos[node] = clockNanos() }
    fun lastSeen(node: NodeId): Long? = lastSeenNanos[node]
    fun forget(node: NodeId) { lastSeenNanos.remove(node) }
    fun snapshot(): Map<NodeId, Long> = lastSeenNanos.toMap()

    fun staleMs(node: NodeId, nowNanos: Long = clockNanos()): Long? {
        val ts = lastSeenNanos[node] ?: return null
        return (nowNanos - ts) / 1_000_000
    }
}
