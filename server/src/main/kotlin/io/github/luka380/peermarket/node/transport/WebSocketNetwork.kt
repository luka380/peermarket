package io.github.luka380.peermarket.node.transport

import io.github.luka380.peermarket.shared.Limits
import io.ktor.client.HttpClient
import io.ktor.client.engine.cio.CIO
import io.ktor.client.plugins.websocket.WebSockets
import io.ktor.client.plugins.websocket.webSocketSession
import io.ktor.server.engine.EmbeddedServer
import io.ktor.server.engine.embeddedServer
import io.ktor.server.netty.Netty
import io.ktor.server.routing.routing
import io.ktor.server.websocket.webSocket
import io.ktor.websocket.Frame
import io.ktor.websocket.WebSocketSession
import io.ktor.websocket.readText
import kotlinx.coroutines.cancel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withTimeoutOrNull
import java.io.Closeable
import io.ktor.server.application.install as installOnServer
import io.ktor.server.websocket.WebSockets as ServerWebSockets

/** Opens connections to other nodes. */
class WebSocketNetwork :
    Network,
    Closeable {
    private val client = HttpClient(CIO) { install(WebSockets) { maxFrameSize = Limits.MAX_PEER_FRAME_BYTES } }

    override suspend fun connect(host: String, port: Int): Connection? =
        try {
            withTimeoutOrNull(Handshake.TIMEOUT_MS) {
                WebSocketConnection(client.webSocketSession(host = host, port = port, path = PATH))
            }
        } catch (_: Exception) {
            currentCoroutineContext().ensureActive()
            // Whatever the reason is, for the caller the other node cannot be reached.
            null
        }

    override fun close() = client.close()

    internal companion object {
        const val PATH = "/peer"
    }
}

/** Waits for connections from other nodes and leaves each one to [accept]. */
class PeerServer(host: String, port: Int, accept: suspend (Connection) -> Unit) : Closeable {
    private val server: EmbeddedServer<*, *> =
        embeddedServer(Netty, port = port, host = host) {
            installOnServer(ServerWebSockets) { maxFrameSize = Limits.MAX_PEER_FRAME_BYTES }
            routing { webSocket(WebSocketNetwork.PATH) { accept(WebSocketConnection(this)) } }
        }

    fun start() {
        server.start(wait = false)
    }

    override fun close() = server.stop(gracePeriodMillis = 100, timeoutMillis = 500)
}

private class WebSocketConnection(private val session: WebSocketSession) : Connection {
    override suspend fun send(text: String) {
        try {
            session.outgoing.send(Frame.Text(text))
        } catch (_: Exception) {
            // Ktor also reports the end of a connection as a cancellation, which is not one of the caller.
            currentCoroutineContext().ensureActive()
        }
    }

    override suspend fun receive(): String? {
        while (true) {
            val frame = session.incoming.receiveCatching().getOrNull() ?: return null
            if (frame is Frame.Text) return frame.readText()
        }
    }

    override fun close() = session.cancel()
}
