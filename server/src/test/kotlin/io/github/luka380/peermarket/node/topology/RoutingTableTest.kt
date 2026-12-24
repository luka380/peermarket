package io.github.luka380.peermarket.node.topology

import io.github.luka380.peermarket.node.config.Settings
import io.github.luka380.peermarket.shared.NodeId
import io.github.luka380.peermarket.shared.Peer
import io.github.luka380.peermarket.shared.Ring
import kotlin.math.log2
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class RoutingTableTest {
    private fun peers(count: Int) = List(count) { Peer(NodeId("node-$it"), "h", 1) }

    @Test
    fun `wanted links include the nearest nodes and halve every distance`() {
        val all = peers(1_000)
        val sizes =
            all.take(50).map { self ->
                val table = RoutingTable(self, { emptyList() }, Settings(), { false })
                val wanted = table.wanted(all)
                val ring = all.filter { it != self }.sortedBy { Ring.distance(self.key, it.key) }
                assertTrue(wanted.containsAll(ring.take(2) + ring.last()))
                for (target in ring) {
                    val distance = Ring.distance(self.key, target.key)
                    val left = (
                        wanted.filter {
                            Ring.distance(self.key, it.key) <= distance
                        }
                    ).minOf { Ring.distance(it.key, target.key) }
                    assertTrue(left <= distance / 2u, "at least half of the way to $target")
                }
                wanted.size
            }
        assertTrue(sizes.average() <= log2(1_000.0) + 3, "${sizes.average()} links")
    }

    @Test
    fun `alone on the ring a node is responsible for everything`() {
        val table = RoutingTable(peers(1).single(), { emptyList() }, Settings(), { false })
        assertTrue(table.isResponsibleFor(0u) && table.isResponsibleFor(ULong.MAX_VALUE))
        assertEquals(null, table.nextHop(5u))
        assertEquals(emptySet(), table.wanted(peers(1)))
    }
}
