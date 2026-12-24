package io.github.luka380.peermarket.node.discovery

import java.net.ServerSocket
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class BootstrapIT {

    private fun freePort(): Int = ServerSocket(0).use { it.localPort }
    private lateinit var srv: BootstrapServer

    @AfterTest fun stop() { if (::srv.isInitialized) srv.stop() }

    @Test fun `requesting when empty returns null`() {
        val port = freePort()
        srv = BootstrapServer(port).also { it.start() }
        val client = BootstrapClient("127.0.0.1", port)
        assertNull(client.requestOneContact())
    }

    @Test fun `register then request returns the registered peer`() {
        val port = freePort()
        srv = BootstrapServer(port).also { it.start() }
        val client = BootstrapClient("127.0.0.1", port)
        client.register("node-A", "10.0.0.1", 7100)
        val got = client.requestOneContact()!!
        assertEquals("node-A", got.nodeId)
        assertEquals("10.0.0.1", got.host)
        assertEquals(7100, got.port)
    }
}
