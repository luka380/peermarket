package io.github.luka380.peermarket.node.market

import java.util.concurrent.CopyOnWriteArrayList
import io.github.luka380.peermarket.node.transport.PeerAddress

/**
 * Per-publisher list of subscriber peers. Append-only with dedupe by [PeerAddress.key].
 * Survives the publisher's life via the shard layer's gossip later;
 * for now it lives entirely in this node's memory.
 */
class SubscriptionStore {
    private val subs = CopyOnWriteArrayList<PeerAddress>()
    fun add(peer: PeerAddress) { if (subs.none { it.key == peer.key }) subs.add(peer) }
    fun remove(peer: PeerAddress) { subs.removeAll { it.key == peer.key } }
    fun snapshot(): List<PeerAddress> = subs.toList()
}
