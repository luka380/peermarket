package org.example.peermarket.ui.store

import org.example.peermarket.shared.id.NodeId

/**
 * Internal async signals. Produced by effect handlers (WebSocket, timers)
 * and folded back into state by the reducer.
 */
sealed interface Action {
    data class AttachedToNode(val nodeId: NodeId, val host: String, val port: Int) : Action
    data object DetachedFromNode : Action
    data class LogLineReceived(val line: String) : Action
    data class SnapshotReceived(
        val nodes: Map<NodeId, NodeView>,
        val links: List<LinkView>,
    ) : Action
    data class WebSocketError(val message: String) : Action
}
