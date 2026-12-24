package io.github.luka380.peermarket.node.discovery

import kotlin.test.Test
import kotlin.test.assertEquals

class StaticDiscoveryTest {
    @Test
    fun parses_host_port_and_excludes_self() {
        val d = StaticDiscovery(
            enabled = { true },
            peers = { listOf("127.0.0.1:7200", " 127.0.0.1:7300 ", "bad-entry", "") },
        )
        val out = d.discover(selfNodeId = "127.0.0.1:7200")
        assertEquals(
            listOf(BootstrapContact("127.0.0.1:7300", "127.0.0.1", 7300)),
            out,
        )
    }

    @Test
    fun disabled_returns_nothing_when_queried_through_service() {
        val d = StaticDiscovery(enabled = { false }, peers = { listOf("127.0.0.1:7300") })
        val svc = DiscoveryService(listOf(d))
        assertEquals(emptyList(), svc.discover("self"))
    }
}
