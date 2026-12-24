package io.github.luka380.peermarket.node.topology

import io.github.luka380.peermarket.shared.id.NodeId
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class FingerTableTest {

    private fun peer(name: String) = FingerTable.Peer(
        nodeId = NodeId(name),
        host = "h", port = 0,
        ringKey = RingKey.of(NodeId(name)),
    )

    @Test fun `empty finger table has no successor`() {
        val ft = FingerTable(self = peer("self"))
        assertNull(ft.successor())
    }

    @Test fun `single peer becomes the successor of every slot`() {
        val self = peer("self")
        val other = peer("p1")
        val ft = FingerTable(self).also { it.upsert(other) }
        assertEquals(other, ft.successor())
    }

    @Test fun `closest preceding finger is selected for routing`() {
        val self = peer("self")
        val p1 = peer("alpha")
        val p2 = peer("bravo")
        val p3 = peer("charlie")
        val ft = FingerTable(self).also {
            it.upsert(p1); it.upsert(p2); it.upsert(p3)
        }
        val target = ULong.MAX_VALUE / 2UL
        val hop = ft.closestPrecedingFinger(target)
        assertTrue(hop != null)
        assertTrue(hop != self)
    }

    @Test fun `remove drops peer from every slot`() {
        val self = peer("self")
        val p1 = peer("p1")
        val ft = FingerTable(self).also { it.upsert(p1) }
        ft.remove(p1.nodeId)
        assertNull(ft.successor())
    }

    @Test fun `neighbors returns deduplicated peers`() {
        val self = peer("self")
        val p1 = peer("p1"); val p2 = peer("p2")
        val ft = FingerTable(self).also { it.upsert(p1); it.upsert(p2) }
        val ns = ft.neighbors()
        assertEquals(setOf(p1.nodeId, p2.nodeId), ns.map { it.nodeId }.toSet())
    }

    @Test fun `routeStep returns null when self is the destination`() {
        val self = peer("self")
        val ft = FingerTable(self)
        kotlin.test.assertNull(ft.routeStep(target = self.ringKey + 1UL))
    }

    @Test fun `routeStep returns a peer when the target lies in someone else's arc`() {
        val self = peer("self")
        val p = peer("p")
        val ft = FingerTable(self).also { it.upsert(p) }
        val hop = ft.routeStep(target = p.ringKey)
        kotlin.test.assertEquals(p.nodeId, hop?.nodeId)
    }
}
