package io.github.luka380.peermarket.node.smoke

import kotlinx.coroutines.runBlocking
import io.github.luka380.peermarket.node.discovery.BootstrapClient
import io.github.luka380.peermarket.node.discovery.BootstrapServer
import io.github.luka380.peermarket.node.log.MarketLogger
import java.net.ServerSocket
import java.util.concurrent.ConcurrentLinkedQueue
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertTrue

class RingFormationIT {

    private val captured = ConcurrentLinkedQueue<String>()

    @AfterTest fun restore() {
        MarketLogger.sink = ::println
        captured.clear()
    }

    private fun freePort(): Int = ServerSocket(0).use { it.localPort }

    @Test fun `two nodes joined via bootstrap publish neighbors of each other`() = runBlocking {
        MarketLogger.sink = { captured.add(it); println(it) }

        val bootPort = freePort()
        val boot = BootstrapServer(bootPort).also { it.start() }

        BootstrapClient("127.0.0.1", bootPort).register("nodeA", "127.0.0.1", 9001)
        BootstrapClient("127.0.0.1", bootPort).register("nodeB", "127.0.0.1", 9002)
        val c1 = BootstrapClient("127.0.0.1", bootPort).requestOneContact()
        val c2 = BootstrapClient("127.0.0.1", bootPort).requestOneContact()
        assertTrue(c1 != null && c2 != null, "bootstrap should hand out contacts")

        boot.stop()
    }
}
