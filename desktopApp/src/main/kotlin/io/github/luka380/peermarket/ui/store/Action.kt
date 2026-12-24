package io.github.luka380.peermarket.ui.store

import io.github.luka380.peermarket.shared.id.NodeId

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
    /** mDNS-sourced peers (the bootstrap-free path on local-network deployments). */
    data class DiscoveryListUpdated(val peers: List<DiscoveredPeer>) : Action
    /** Peers learned from the attached node's snapshot — the P2P expansion path. */
    data class SnapshotPeerExpansion(val peers: List<DiscoveredPeer>) : Action
    /** Full graph view: every node + every undirected edge the GUI could see
     *  by probing every discovered peer's snapshot. Replaces the star view. */
    data class MeshExpansionResult(
        val nodes: Map<NodeId, NodeView>,
        val links: List<LinkView>,
        val peers: List<DiscoveredPeer>,
    ) : Action
    data class SettingsReceived(val settings: Map<String, String>) : Action
}
