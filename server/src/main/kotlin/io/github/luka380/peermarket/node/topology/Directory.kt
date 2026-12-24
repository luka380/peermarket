package io.github.luka380.peermarket.node.topology

import io.github.luka380.peermarket.shared.id.NodeId
import java.util.concurrent.ConcurrentHashMap

/**
 * Full nodeId → addressing map for the whole cluster. Distinct from the
 * [FingerTable], which is capped by MAX_NEIGHBORS — the Directory grows
 * without limit so any node can be reached by id, not just direct neighbors.
 *
 * Sources of entries:
 *   • HELLO/WELCOME handshakes
 *   • WELCOME.knownPeers
 *   • Periodic directory gossip (broadcast piggy-backed on membership gossip)
 *
 * Consumers:
 *   • outboundAdapter: when a target nodeId isn't in the finger table, look it
 *     up here and dial host:port directly via LinkManager.
 */
class Directory {

    private val map = ConcurrentHashMap<NodeId, FingerTable.Peer>()

    fun record(peer: FingerTable.Peer) {
        // Always keep the freshest controlPort/controlHost record. (Existing
        // entries with controlPort=0 should be overwritten by ones with > 0.)
        map.merge(peer.nodeId, peer) { existing, incoming ->
            if (incoming.controlPort > 0 || existing.controlPort == 0) incoming else existing
        }
    }

    fun lookup(nodeId: NodeId): FingerTable.Peer? = map[nodeId]

    fun forget(nodeId: NodeId) { map.remove(nodeId) }

    fun snapshot(): List<FingerTable.Peer> = map.values.toList()
}
