package io.github.luka380.peermarket.node.topology

import io.github.luka380.peermarket.node.log.MarketLogger
import io.github.luka380.peermarket.shared.id.NodeId
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals

class NeighborManagerTest {

    private val captured = mutableListOf<String>()

    @BeforeTest fun install() { MarketLogger.sink = { captured.add(it) } }
    @AfterTest  fun restore() { MarketLogger.sink = ::println; captured.clear() }

    private fun peer(name: String) = FingerTable.Peer(
        nodeId = NodeId(name), host = "h", port = 0, ringKey = RingKey.of(NodeId(name)),
    )

    @Test fun `adding peers emits SYS-NEIGHBORS once per actual change`() {
        val self = peer("self")
        val ft = FingerTable(self)
        val nm = NeighborManager(self.nodeId, ft, maxNeighbors = { 8 })

        nm.observe(peer("alpha"))
        nm.observe(peer("bravo"))
        nm.observe(peer("alpha"))   // no-op

        val lines = captured.filter { it.startsWith("[SYS-NEIGHBORS]") }
        assertEquals(2, lines.size, "expected exactly 2 changes; got $lines")
    }

    @Test fun `removing the only peer logs an empty neighbors line`() {
        val self = peer("self")
        val ft = FingerTable(self)
        val nm = NeighborManager(self.nodeId, ft, maxNeighbors = { 8 })
        nm.observe(peer("alpha"))
        nm.forget(NodeId("alpha"))
        assertEquals("[SYS-NEIGHBORS] my_id:self neighbors:", captured.last())
    }

    @Test fun `cap drops the furthest peer when exceeded`() {
        val self = peer("self")
        val ft = FingerTable(self)
        val nm = NeighborManager(self.nodeId, ft, maxNeighbors = { 2 })
        nm.observe(peer("a"))
        nm.observe(peer("b"))
        nm.observe(peer("c"))
        assertEquals(2, ft.neighbors().size)
    }
}
