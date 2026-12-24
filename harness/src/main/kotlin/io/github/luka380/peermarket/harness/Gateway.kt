package io.github.luka380.peermarket.harness

import io.github.luka380.peermarket.shared.Limits
import io.github.luka380.peermarket.shared.NodeId
import io.github.luka380.peermarket.shared.Peer
import io.github.luka380.peermarket.shared.control.ControlAddress
import io.github.luka380.peermarket.shared.control.ControlClient
import io.github.luka380.peermarket.shared.control.hangUp
import io.github.luka380.peermarket.shared.protocol.GatewayPeers
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.server.application.Application
import io.ktor.server.application.install
import io.ktor.server.engine.embeddedServer
import io.ktor.server.netty.Netty
import io.ktor.server.request.header
import io.ktor.server.request.host
import io.ktor.server.response.respond
import io.ktor.server.response.respondText
import io.ktor.server.routing.get
import io.ktor.server.routing.routing
import io.ktor.server.websocket.WebSockets
import io.ktor.server.websocket.webSocket
import io.ktor.websocket.CloseReason
import io.ktor.websocket.Frame
import io.ktor.websocket.WebSocketSession
import io.ktor.websocket.readText
import kotlinx.coroutines.cancel
import kotlinx.coroutines.cancelChildren
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.selects.select
import kotlinx.serialization.json.Json
import java.io.Closeable
import java.util.concurrent.ConcurrentHashMap

/**
 * The one door from the host into a cluster that runs in containers. It knows the nodes by asking the first ones for
 * their neighbours, those for theirs, and so on, and passes control connections on to exactly these nodes.
 */
class Gateway(
    private val seeds: List<ControlAddress>,
    host: String,
    port: Int,
    private val client: ControlClient = ControlClient(),
) : Closeable {
    private val nodes = ConcurrentHashMap<NodeId, Peer>()

    private val server = embeddedServer(Netty, port = port, host = host) { install(this) }

    fun start() {
        server.start(wait = false)
    }

    override fun close() {
        server.stop(gracePeriodMillis = 100, timeoutMillis = 500)
        client.close()
    }

    private fun install(application: Application) {
        application.install(WebSockets) { maxFrameSize = Limits.MAX_CONTROL_FRAME_BYTES }
        application.launch {
            while (true) {
                val found = client.explore(seeds + nodes.values.map { ControlAddress(it.controlHost, it.controlPort) })
                nodes.keys.retainAll(found.keys)
                nodes += found.mapValues { it.value.self }
                delay(EXPLORE_PAUSE_MS)
            }
        }
        application.routing {
            get("/peers") {
                if (call.request.header(HttpHeaders.Origin) != null || !isLocalName(call.request.host())) {
                    call.respond(HttpStatusCode.Forbidden)
                } else {
                    val answer = GatewayPeers(nodes.values.sortedBy { it.id })
                    call.respondText(Json.encodeToString(answer), ContentType.Application.Json)
                }
            }
            webSocket("/nodes/{id}/control") {
                val node = nodes[NodeId(call.parameters["id"].orEmpty())]
                if (call.request.header(HttpHeaders.Origin) != null) {
                    hangUp(CloseReason(CloseReason.Codes.VIOLATED_POLICY, "not for web pages"))
                } else if (node == null) {
                    hangUp(CloseReason(CloseReason.Codes.VIOLATED_POLICY, "there is no such node"))
                } else {
                    tunnel(this, node, history = call.request.queryParameters["history"] == "true")
                }
            }
        }
    }

    private suspend fun tunnel(outside: WebSocketSession, node: Peer, history: Boolean) {
        try {
            val inside = client.connect(ControlAddress(node.controlHost, node.controlPort), history)
            try {
                coroutineScope {
                    val requests = launch { pass(outside, inside) }
                    val answers = launch { pass(inside, outside) }
                    // Whichever side goes first, the other one is of no use any more.
                    select {
                        requests.onJoin {}
                        answers.onJoin {}
                    }
                    coroutineContext.cancelChildren()
                }
            } finally {
                inside.cancel()
            }
        } catch (_: Exception) {
            currentCoroutineContext().ensureActive()
            // The node is gone. Closing the outer connection says so.
        }
        outside.hangUp(CloseReason(CloseReason.Codes.GOING_AWAY, "the node has ended the connection"))
    }

    private suspend fun pass(from: WebSocketSession, to: WebSocketSession) {
        for (frame in from.incoming) if (frame is Frame.Text) to.send(Frame.Text(frame.readText()))
    }

    /**
     * A web page can make its own name point to this address, and then ask without an Origin. The name still shows it:
     * it has a dot in it, unlike the names of machines in a local network and in Docker.
     */
    private fun isLocalName(host: String): Boolean =
        '.' !in host || ':' in host || host.all { it.isDigit() || it == '.' }

    private companion object {
        const val EXPLORE_PAUSE_MS = 2_000L
    }
}
