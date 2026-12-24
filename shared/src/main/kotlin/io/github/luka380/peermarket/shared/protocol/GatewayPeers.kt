package io.github.luka380.peermarket.shared.protocol

import io.github.luka380.peermarket.shared.Peer
import kotlinx.serialization.Serializable

/** Answer of the gateway to `GET /peers`: the nodes that can be reached through its tunnel. */
@Serializable
data class GatewayPeers(val peers: List<Peer>)
