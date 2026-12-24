package io.github.luka380.peermarket.node.transport

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import java.net.InetAddress
import java.net.ServerSocket
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class WebSocketNetworkTest {
    private val port = ServerSocket(0, 1, InetAddress.getLoopbackAddress()).use { it.localPort }

    private fun withConnection(test: suspend (caller: Connection, answering: Connection) -> Unit) {
        val accepted = CompletableDeferred<Connection>()
        PeerServer("127.0.0.1", port) {
            accepted.complete(it)
            awaitCancellation()
        }.use { server ->
            server.start()
            WebSocketNetwork().use { network ->
                runBlocking {
                    withTimeout(10_000) {
                        val caller = assertNotNull(network.connect("127.0.0.1", port))
                        test(caller, accepted.await())
                    }
                }
            }
        }
    }

    @Test
    fun `texts arrive on both sides`() =
        withConnection { caller, answering ->
            caller.send("hello")
            assertEquals("hello", answering.receive())
            answering.send("welcome")
            assertEquals("welcome", caller.receive())
        }

    @Test
    fun `when the caller closes, the other side notices`() =
        withConnection { caller, answering ->
            caller.close()
            assertNull(answering.receive())
        }

    @Test
    fun `when the answering side closes, the caller notices`() =
        withConnection { caller, answering ->
            answering.close()
            assertNull(caller.receive())
        }

    @Test
    fun `using a connection that has ended does not end whoever uses it`() =
        withConnection { caller, answering ->
            answering.close()
            assertNull(caller.receive())
            caller.send("too late")
            answering.send("too late")
            assertNull(answering.receive())
            caller.close()
            caller.send("too late")
        }

    @Test
    fun `nobody there is no connection`() =
        runBlocking { WebSocketNetwork().use { assertNull(it.connect("127.0.0.1", port)) } }
}
