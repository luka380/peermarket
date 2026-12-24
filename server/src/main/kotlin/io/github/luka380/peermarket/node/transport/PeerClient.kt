package io.github.luka380.peermarket.node.transport

import io.ktor.client.HttpClient
import io.ktor.client.engine.cio.CIO
import io.ktor.client.plugins.websocket.DefaultClientWebSocketSession
import io.ktor.client.plugins.websocket.WebSockets
import io.ktor.client.plugins.websocket.webSocketSession
import io.ktor.http.HttpMethod
import io.ktor.websocket.Frame
import io.ktor.websocket.readText
import kotlinx.coroutines.channels.consumeEach
import io.github.luka380.peermarket.shared.proto.Envelope
import io.github.luka380.peermarket.shared.proto.EnvelopeJson

class PeerClient {

    val http: HttpClient = HttpClient(CIO) {
        install(WebSockets)
    }

    suspend fun open(host: String, port: Int): DefaultClientWebSocketSession =
        http.webSocketSession(
            method = HttpMethod.Get,
            host = host,
            port = port,
            path = "/ws",
        )

    suspend fun pump(
        session: DefaultClientWebSocketSession,
        onInbound: suspend (Envelope) -> Unit,
    ) {
        session.incoming.consumeEach { frame ->
            if (frame is Frame.Text) onInbound(EnvelopeJson.decode(frame.readText()))
        }
    }

    suspend fun send(session: DefaultClientWebSocketSession, env: Envelope) {
        session.send(Frame.Text(EnvelopeJson.encode(env)))
    }

    fun close() = http.close()
}
