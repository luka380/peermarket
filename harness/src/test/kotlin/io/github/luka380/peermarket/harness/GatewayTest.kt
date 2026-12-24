package io.github.luka380.peermarket.harness

import io.github.luka380.peermarket.shared.control.ControlAddress
import io.ktor.client.HttpClient
import io.ktor.client.engine.cio.CIO
import io.ktor.client.plugins.websocket.WebSockets
import io.ktor.client.plugins.websocket.webSocket
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.statement.bodyAsText
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import kotlinx.coroutines.runBlocking
import java.net.InetAddress
import java.net.ServerSocket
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

    @Test
    fun `it is no way to anything but known nodes`() =
        withGateway { client, port ->
            assertEquals("""{"peers":[]}""", client.get("http://127.0.0.1:$port/peers").bodyAsText())
            for (name in listOf("node-9", "127.0.0.1:22", "%2e%2e")) {
                client.webSocket(host = "127.0.0.1", port = port, path = "/nodes/$name/control") {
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
            client.webSocket(
                host = "127.0.0.1",
                port = port,
                path = "/nodes/x/control",
                request = { header(HttpHeaders.Origin, "https://example.com") },
            ) {
                assertEquals("not for web pages", closeReason.await()?.message)
            }
        }
}
