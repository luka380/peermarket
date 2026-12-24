package io.github.luka380.peermarket.harness

import io.github.luka380.peermarket.shared.control.ControlAddress
import io.github.luka380.peermarket.shared.control.ControlClient
import io.github.luka380.peermarket.shared.protocol.RunCommand
import io.ktor.server.application.install
import io.ktor.server.engine.embeddedServer
import io.ktor.server.netty.Netty
import io.ktor.server.routing.routing
import io.ktor.server.websocket.WebSockets
import io.ktor.server.websocket.webSocket
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import java.net.InetAddress
import java.net.ServerSocket
import kotlin.test.Test

/**
 * The other side may hang up at any moment, also while something is being sent to it. With the function of Ktor that is
 * made for such conversations, about one in a hundred of them then never ended.
 */
class HangUpTest {
    @Test
    fun `every conversation ends when the other side hangs up`() {
        val port = ServerSocket(0, 1, InetAddress.getLoopbackAddress()).use { it.localPort }
        val server =
            embeddedServer(Netty, port = port, host = "127.0.0.1") {
                install(WebSockets) { maxFrameSize = 1_000 }
                routing { webSocket("/control") { while (!incoming.receiveCatching().isClosed) continue } }
            }.start(wait = false)
        try {
            val tooLong = RunCommand(1, "x".repeat(8_000_000))
            runBlocking {
                repeat(CONVERSATIONS) {
                    withTimeout(LIMIT_MS) {
                        ControlClient().use { client ->
                            client.open(ControlAddress("127.0.0.1", port)) {
                                val _ = runCatching { send(tooLong) }
                                while (next() != null) continue
                            }
                        }
                    }
                }
            }
        } finally {
            server.stop(gracePeriodMillis = 100, timeoutMillis = 500)
        }
    }

    private companion object {
        const val CONVERSATIONS = 300
        const val LIMIT_MS = 10_000L
    }
}
