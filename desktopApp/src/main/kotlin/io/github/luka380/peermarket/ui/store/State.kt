package io.github.luka380.peermarket.ui.store

import io.github.luka380.peermarket.shared.id.NodeId

/**
 * Immutable MVI state. The whole UI is a function of this.
 */
data class State(
    val attachedNode: NodeId? = null,
    val attachedHost: String? = null,
    val attachedPort: Int? = null,
    val nodes: Map<NodeId, NodeView> = emptyMap(),
    val links: List<LinkView> = emptyList(),
    val logs: List<String> = emptyList(),
    val pendingForms: PendingForms = PendingForms(),
    val discovered: List<DiscoveredPeer> = emptyList(),
    val mdnsPeers: List<DiscoveredPeer> = emptyList(),
    val snapshotPeers: List<DiscoveredPeer> = emptyList(),
    val settings: Map<String, String> = emptyMap(),
)

/** A node found via mDNS browse of `_peermarket._tcp.local.`. */
data class DiscoveredPeer(
    val nodeId: String,
    val host: String,
    val listenPort: Int,
    val controlPort: Int,
)

data class NodeView(
    val id: NodeId,
    val host: String,
    val port: Int,
    val health: Health,
    val shards: List<String>,
    val lamport: Long,
)

enum class Health { LIVE, SUSPECT, DEAD, UNKNOWN }

data class LinkView(
    val a: NodeId,
    val b: NodeId,
    val rttMs: Int,
    val simulatedMs: Int,
)

data class PendingForms(
    val listItemName: String = "",
    val listItemQty: String = "",
    val searchQuery: String = "",
    val buyItemId: String = "",
    val buyQty: String = "",
)
