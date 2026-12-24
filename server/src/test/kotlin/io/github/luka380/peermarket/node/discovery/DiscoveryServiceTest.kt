package io.github.luka380.peermarket.node.discovery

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

    @Test
    fun throwing_provider_is_isolated() {
        val boom = object : DiscoveryProvider {
            override val name = "boom"
            override fun isEnabled() = true
            override fun discover(selfNodeId: String): List<BootstrapContact> = throw RuntimeException("boom")
        }
        val ok = stub("ok", true, BootstrapContact("n1", "h1", 1))
        val svc = DiscoveryService(listOf(boom, ok))
        assertEquals(listOf("n1"), svc.discover("self").map { it.nodeId })
    }

    @Test
    fun advertise_only_enabled_and_isolates_failures() {
        val advertised = mutableListOf<String>()
        fun rec(n: String, on: Boolean, throwing: Boolean = false) = object : DiscoveryProvider {
            override val name = n
            override fun isEnabled() = on
            override fun discover(selfNodeId: String) = emptyList<BootstrapContact>()
            override fun advertise(self: SelfContact) {
                if (throwing) throw RuntimeException("x")
                advertised += n
            }
        }
        val self = SelfContact("self", "h", 1, "h", 2)
        val svc = DiscoveryService(listOf(rec("a", true), rec("b", false), rec("c", true, throwing = true)))
        svc.advertise(self)
        assertEquals(listOf("a"), advertised)   // b skipped (disabled), c threw but didn't break a
    }
}
