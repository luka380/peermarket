package io.github.luka380.peermarket.harness

import io.github.luka380.peermarket.shared.control.ControlAddress
import io.ktor.client.HttpClient
import io.ktor.client.engine.cio.CIO
import io.ktor.client.plugins.websocket.DefaultClientWebSocketSession
import io.ktor.client.plugins.websocket.WebSockets
import io.ktor.client.plugins.websocket.webSocketSession
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.statement.bodyAsText
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** What the gateway refuses. The tests of the desktop app use it together with real nodes. */
class GatewayTest {
    private fun withGateway(test: suspend (HttpClient, Int) -> Unit) {
        val port = ServerSocket(0, 1, InetAddress.getLoopbackAddress()).use { it.localPort }
        Gateway(listOf(ControlAddress("127.0.0.1", 1)), "127.0.0.1", port).use { gateway ->
            gateway.start()
            HttpClient(CIO) { install(WebSockets) }.use { client -> runBlocking { test(client, port) } }
        }
    }

    /** Always comes to an end, unlike the function `webSocket` of Ktor, see HangUpTest. */
    private suspend fun HttpClient.talk(
        port: Int,
        path: String,
        origin: String? = null,
        block: suspend DefaultClientWebSocketSession.() -> Unit,
    ) = withTimeout(LIMIT_MS) {
        val session =
            webSocketSession(host = "127.0.0.1", port = port, path = path) {
                origin?.let { header(HttpHeaders.Origin, it) }
            }
        session.block()
        session.cancel()
    }

    @Test
    fun `it is no way to anything but known nodes`() =
        withGateway { client, port ->
            assertEquals("""{"peers":[]}""", client.get("http://127.0.0.1:$port/peers").bodyAsText())
            for (name in listOf("node-9", "127.0.0.1:22", "%2e%2e")) {
                client.talk(port, "/nodes/$name/control") {
                    assertNull(incoming.receiveCatching().getOrNull())
                    assertEquals("there is no such node", closeReason.await()?.message)
                }
            }
        }

    @Test
    fun `web pages are turned away`() =
        withGateway { client, port ->
            val answer = client.get("http://127.0.0.1:$port/peers") {
                header(HttpHeaders.Origin, "https://example.com")
            }
            assertEquals(HttpStatusCode.Forbidden, answer.status)
            client.talk(port, "/nodes/x/control", origin = "https://example.com") {
                assertEquals("not for web pages", closeReason.await()?.message)
            }
        }

    @Test
    fun `a web page cannot pretend that its own name is the one of the gateway`() =
        withGateway { _, port ->
            // Sent by hand, because a client writes the name it has connected to.
            fun statusFor(host: String): String =
                Socket("127.0.0.1", port).use { socket ->
                    socket.soTimeout = LIMIT_MS.toInt()
                    socket.getOutputStream().write("GET /peers HTTP/1.1\r\nHost: $host\r\n\r\n".toByteArray())
                    socket.getInputStream().bufferedReader().readLine().split(' ')[1]
                }
            for (local in listOf("127.0.0.1:$port", "localhost:$port", "gateway:7700", "[::1]:$port")) {
                assertEquals("200", statusFor(local), local)
            }
            for (name in listOf("evil.example.com:$port", "127.0.0.1.example.com")) {
                assertEquals("403", statusFor(name), name)
            }
        }

    private companion object {
        const val LIMIT_MS = 20_000L
    }
}
