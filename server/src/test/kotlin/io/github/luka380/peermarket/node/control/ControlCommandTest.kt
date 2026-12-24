package io.github.luka380.peermarket.node.control

import io.github.luka380.peermarket.shared.control.ControlAddress
import io.github.luka380.peermarket.shared.control.ControlClient
import io.github.luka380.peermarket.shared.protocol.Alive
import io.github.luka380.peermarket.shared.protocol.AreYouThere
import io.github.luka380.peermarket.shared.protocol.ControlWire
import io.github.luka380.peermarket.shared.protocol.Done
import io.github.luka380.peermarket.shared.protocol.LogLine
import io.ktor.server.application.install
import io.ktor.server.engine.embeddedServer
import io.ktor.server.netty.Netty
import io.ktor.server.routing.Route
import io.ktor.server.routing.routing
import io.ktor.server.websocket.WebSockets
import io.ktor.server.websocket.webSocket
import io.ktor.server.websocket.webSocketRaw
import io.ktor.websocket.Frame
import io.ktor.websocket.readText
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import java.net.InetAddress
import java.net.ServerSocket
import kotlin.test.Test
import kotlin.test.assertEquals

/** A process that is frozen still has its connections and its open port, but nobody in it answers. */
class ControlCommandTest {
    private val lines = ArrayList<String>()

    private fun run(port: Int, command: String, print: (String) -> Unit = { lines += it }): Int =
        runBlocking {
            withTimeout(LIMIT_MS) {
                ControlCommand.run(ControlAddress("127.0.0.1", port), command, ControlClient(PATIENCE_MS), print)
            }
        }

    private fun withNode(node: Route.() -> Unit, test: (Int) -> Unit) {
        val port = ServerSocket(0, 1, InetAddress.getLoopbackAddress()).use { it.localPort }
        val server =
            embeddedServer(Netty, port = port, host = "127.0.0.1") {
                install(WebSockets)
                routing(node)
            }.start(wait = false)
        try {
            test(port)
        } finally {
            server.stop(gracePeriodMillis = 100, timeoutMillis = 500)
        }
    }

    @Test
    fun `a node that is frozen from the start is given up`() =
        ServerSocket(0, 10, InetAddress.getLoopbackAddress()).use { frozen ->
            assertEquals(1, run(frozen.localPort, "search x"))
            assertEquals(listOf("[ERROR] no node answers at 127.0.0.1:${frozen.localPort}"), lines)
        }

    @Test
    fun `a node that freezes in the middle of a command is given up, also in the middle of stop`() =
        withNode({
            webSocketRaw("/control") {
                outgoing.send(Frame.Text(ControlWire.encode(LogLine("working"))))
                awaitCancellation()
            }
        }) { port ->
            for (command in listOf("search x", "stop")) {
                lines.clear()
                assertEquals(1, run(port, command))
                val reason = "[ERROR] the node at 127.0.0.1:$port does not answer any more, so the result is unknown"
                assertEquals(listOf("working", reason), lines)
            }
        }

    @Test
    fun `a command may take as long as it needs`() =
        withNode({
            webSocket("/control") {
                launch {
                    delay(PATIENCE_MS * 2)
                    outgoing.send(Frame.Text(ControlWire.encode(Done(1))))
                }
                for (frame in incoming) {
                    if (ControlWire.decodeRequest((frame as Frame.Text).readText()) == AreYouThere) {
                        outgoing.send(Frame.Text(ControlWire.encode(Alive)))
                    }
                }
            }
        }) { port ->
            assertEquals(0, run(port, "stop"))
            assertEquals(emptyList(), lines)
        }

    @Test
    fun `whoever reads the output may take a break`() {
        val sent = List(5_000) { "line $it" }
        withNode({
            webSocket("/control") {
                sent.forEach { outgoing.send(Frame.Text(ControlWire.encode(LogLine(it)))) }
                outgoing.send(Frame.Text(ControlWire.encode(Done(1))))
                awaitCancellation()
            }
        }) { port ->
            // Like a pager that shows the first page and waits for a key.
            val code =
                run(port, "status") {
                    if (lines.isEmpty()) Thread.sleep(PATIENCE_MS * 2)
                    lines += it
                }
            assertEquals(0 to sent, code to lines)
        }
    }

    @Test
    fun `a node that ends without a goodbye has stopped, or has left a command unfinished`() =
        withNode({ webSocketRaw("/control") { incoming.receive() } }) { port ->
            assertEquals(0, run(port, "stop"))
            assertEquals(1, run(port, "search x"))
            assertEquals(
                listOf("[ERROR] the node at 127.0.0.1:$port has ended the connection before the command was finished"),
                lines,
            )
        }

    private companion object {
        /** Long enough for a node that is alive to answer in time, even if the machine has a lot to do. */
        const val PATIENCE_MS = 4_000L
        const val LIMIT_MS = 60_000L
    }
}
