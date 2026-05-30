package org.example.peermarket.node.discovery

import kotlin.test.Test
import kotlin.test.assertEquals

class DiscoveryServiceTest {

    private fun stub(name: String, on: Boolean, vararg c: BootstrapContact) =
        object : DiscoveryProvider {
            override val name = name
            override fun isEnabled() = on
            override fun discover(selfNodeId: String) = c.toList()
        }

    @Test
    fun unions_dedupes_by_nodeId_and_drops_self() {
        val a = stub("static", true,
            BootstrapContact("n1", "h1", 1), BootstrapContact("n2", "h2", 2))
        val b = stub("bootstrap", true,
            BootstrapContact("n2", "h2", 2), BootstrapContact("self", "hs", 9),
            BootstrapContact("n3", "h3", 3))
        val svc = DiscoveryService(listOf(a, b))
        val out = svc.discover(selfNodeId = "self").map { it.nodeId }
        assertEquals(listOf("n1", "n2", "n3"), out)
    }

    @Test
    fun skips_disabled_providers() {
        val a = stub("static", false, BootstrapContact("n1", "h1", 1))
        val b = stub("bootstrap", true, BootstrapContact("n2", "h2", 2))
        val svc = DiscoveryService(listOf(a, b))
        assertEquals(listOf("n2"), svc.discover("self").map { it.nodeId })
    }
}
