package io.github.luka380.peermarket.node.transport

import io.ktor.serialization.kotlinx.json.json
import io.ktor.server.application.install
import io.ktor.server.engine.EmbeddedServer
import io.ktor.server.engine.embeddedServer
import io.ktor.server.netty.Netty
import io.ktor.server.plugins.contentnegotiation.ContentNegotiation
import io.ktor.server.routing.routing
import io.ktor.server.websocket.WebSockets
import io.ktor.server.websocket.pingPeriod
import io.ktor.server.websocket.timeout
import io.ktor.server.websocket.webSocket
import io.ktor.websocket.Frame
import io.ktor.websocket.readText
import kotlinx.coroutines.channels.consumeEach
import io.github.luka380.peermarket.shared.proto.Envelope
import io.github.luka380.peermarket.shared.proto.EnvelopeJson
import kotlin.time.Duration.Companion.seconds

class PeerServer(
    private val listenPort: Int,
    private val onInbound: suspend (Envelope, suspend (Envelope) -> Unit) -> Unit,
) {
    private var engine: EmbeddedServer<*, *>? = null

    fun start() {
        engine = embeddedServer(Netty, port = listenPort, host = "0.0.0.0") {
            install(WebSockets) {
                pingPeriod = 15.seconds
                timeout = 60.seconds
            }
            install(ContentNegotiation) { json() }
            routing {
                webSocket("/ws") {
                    val send: suspend (Envelope) -> Unit = { env ->
                        send(Frame.Text(EnvelopeJson.encode(env)))
                    }
                    incoming.consumeEach { frame ->
                        if (frame is Frame.Text) {
                            val env = EnvelopeJson.decode(frame.readText())
                            onInbound(env, send)
                        }
                    }
                }
            }
        }.also { it.start(wait = false) }
    }

    fun stop() {
        engine?.stop(gracePeriodMillis = 250, timeoutMillis = 1_000)
        engine = null
    }
}
