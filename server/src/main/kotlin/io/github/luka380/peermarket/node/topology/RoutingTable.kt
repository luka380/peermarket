package io.github.luka380.peermarket.node.topology

import io.github.luka380.peermarket.node.config.Settings
import io.github.luka380.peermarket.node.transport.Link
import io.github.luka380.peermarket.shared.NodeId
import io.github.luka380.peermarket.shared.Peer
import io.github.luka380.peermarket.shared.Ring

/**
 * Chord: every node is responsible for the arc of the ring between the node before it and itself, and has links to the
 * nodes next to it and to nodes 1/2, 1/4, 1/8, ... of the ring away. A message halves its distance with every hop, so
 * both the number of links and the number of hops grow with the logarithm of the number of nodes.
 */
class RoutingTable(
    private val self: Peer,
    private val links: () -> Collection<Link>,
    private val settings: Settings,
    private val isSuspected: (NodeId) -> Boolean,
) {
    val successor: Peer? get() = links().minByOrNull { Ring.distance(self.key, it.peer.key) }?.peer
    val predecessor: Peer? get() = links().maxByOrNull { Ring.distance(self.key, it.peer.key) }?.peer

    fun isResponsibleFor(key: ULong): Boolean = predecessor?.let { Ring.inArc(key, it.key, self.key) } ?: true

    /** The neighbour that is closest before [key], or null when this node itself is. */
    fun nextHop(key: ULong): Link? {
        val own = Ring.distance(self.key, key)
        val closer = links().filter { Ring.distance(it.peer.key, key) < own }
        return closer.filter(::isGood).ifEmpty { closer }.minByOrNull { Ring.distance(it.peer.key, key) }
    }

    /** The [count] nodes a new node would like to know first when it is placed at [key]. */
    fun around(key: ULong, known: Collection<Peer>, count: Int): List<Peer> {
        val sorted = (known + self).distinctBy { it.id }.sortedBy { Ring.distance(key, it.key) }
        return if (sorted.size <= 2 * count) sorted else sorted.take(count) + sorted.takeLast(count)
    }

    /** Which of the [known] nodes this node should have links to. */
    fun wanted(known: Collection<Peer>): Set<Peer> {
        val sorted = known.filter { it.id != self.id }.sortedBy { Ring.distance(self.key, it.key) }
        if (sorted.isEmpty()) return emptySet()
        val wanted = LinkedHashSet<Peer>()
        wanted += sorted.take(NEAREST)
        wanted += sorted.last()
        for (exponent in fingers(sorted[minOf(NEAREST, sorted.size) - 1])) {
            sorted.firstOrNull { Ring.distance(self.key, it.key) >= 1UL shl exponent }?.let { wanted += it }
        }
        return wanted
    }

    /** The fingers that reach further than [nearest], as powers of two. The shorter ones would all lead there. */
    fun fingers(nearest: Peer): IntRange {
        val distance = Ring.distance(self.key, nearest.key)
        return (ULong.SIZE_BITS - distance.countLeadingZeroBits())..63
    }

    private fun isGood(link: Link) =
        !isSuspected(link.peer.id) && (link.roundTripMs ?: 0) <= settings.slowLinkMs

    companion object {
        /** Links to the nodes directly after this one. The ring stays closed when one of them dies. */
        const val NEAREST = 2
    }
}
