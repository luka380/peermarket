package io.github.luka380.peermarket.harness

import io.github.luka380.peermarket.shared.NodeId
import io.github.luka380.peermarket.shared.Peer
import io.github.luka380.peermarket.shared.control.ControlAddress
import io.github.luka380.peermarket.shared.control.ControlClient
import io.github.luka380.peermarket.shared.protocol.ControlWire
import io.github.luka380.peermarket.shared.protocol.NodeStatus
import io.ktor.server.application.install
import io.ktor.server.engine.embeddedServer
import io.ktor.server.netty.Netty
import io.ktor.server.routing.routing
import io.ktor.server.websocket.WebSockets
import io.ktor.server.websocket.webSocketRaw
import io.ktor.websocket.Frame
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import java.net.InetAddress
import java.net.ServerSocket
import kotlin.test.Test
import kotlin.test.assertIs
import kotlin.test.assertNull

class FrozenNodeTest {
    private fun freePort() = ServerSocket(0, 1, InetAddress.getLoopbackAddress()).use { it.localPort }

    @Test
    fun `whoever is connected to a node through the gateway hears that it has frozen`() {
        val port = freePort()
        val self = Peer(NodeId("node"), "127.0.0.1", port, "127.0.0.1", port)
        val status = NodeStatus(self, true, emptyList(), emptyList(), null, null, 0, 0, emptyList(), emptyMap())
        // It says who it is, and nothing after that.
        val node =
            embeddedServer(Netty, port = port, host = "127.0.0.1") {
                install(WebSockets)
                routing {
                    webSocketRaw("/control") {
                        outgoing.send(Frame.Text(ControlWire.encode(status)))
                        awaitCancellation()
                    }
                }
            }.start(wait = false)
        val entrance = freePort()
        try {
            Gateway(
                listOf(ControlAddress("127.0.0.1", port)),
                "127.0.0.1",
                entrance,
                ControlClient(500),
            ).use { gateway ->
                gateway.start()
                val way = ControlAddress("127.0.0.1", entrance, "/nodes/node/control")
                // This client has all the patience in the world with the gateway, which must notice it itself.
                ControlClient(60_000).use { client ->
                    runBlocking {
                        withTimeout(15_000) {
                            while (client.status(way) == null) delay(100)
                            client.open(way) {
                                assertIs<NodeStatus>(next())
                                assertNull(next())
                            }
                        }
                    }
                }
            }
        } finally {
            node.stop(gracePeriodMillis = 100, timeoutMillis = 500)
        }
    }
}
