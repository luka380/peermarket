package io.github.luka380.peermarket.node.control

import io.github.luka380.peermarket.node.MarketNode
import io.github.luka380.peermarket.node.NodeRuntime
import io.github.luka380.peermarket.node.cli.CommandRunner
import io.github.luka380.peermarket.shared.Limits
import io.github.luka380.peermarket.shared.control.hangUp
import io.github.luka380.peermarket.shared.protocol.Alive
import io.github.luka380.peermarket.shared.protocol.AreYouThere
import io.github.luka380.peermarket.shared.protocol.ControlEvent
import io.github.luka380.peermarket.shared.protocol.ControlWire
import io.github.luka380.peermarket.shared.protocol.Crash
import io.github.luka380.peermarket.shared.protocol.Done
import io.github.luka380.peermarket.shared.protocol.LogLine
import io.github.luka380.peermarket.shared.protocol.MalformedMessage
import io.github.luka380.peermarket.shared.protocol.NodeCommand
import io.github.luka380.peermarket.shared.protocol.NodeStatus
import io.github.luka380.peermarket.shared.protocol.RunCommand
import io.github.luka380.peermarket.shared.protocol.SetDelay
import io.github.luka380.peermarket.shared.protocol.Started
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.server.application.install
import io.ktor.server.engine.embeddedServer
import io.ktor.server.netty.Netty
import io.ktor.server.request.header
import io.ktor.server.response.respondText
import io.ktor.server.routing.get
import io.ktor.server.routing.routing
import io.ktor.server.websocket.DefaultWebSocketServerSession
import io.ktor.server.websocket.WebSockets
import io.ktor.server.websocket.webSocket
import io.ktor.websocket.CloseReason
import io.ktor.websocket.Frame
import io.ktor.websocket.readText
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.Closeable

/**
 * Lets the desktop app and `ctl` watch and command this node. Whoever can connect can do everything, so it listens
 * only on this machine unless configured otherwise. Web pages are turned away: a browser would let any page connect.
 */
class ControlServer(
    host: String,
    port: Int,
    private val node: MarketNode,
    private val runtime: NodeRuntime,
    private val runner: CommandRunner,
    private val crash: () -> Unit,
) : Closeable {
    private val recent = ArrayDeque<String>()
    private val server =
        embeddedServer(Netty, port = port, host = host) {
            install(WebSockets) { maxFrameSize = Limits.MAX_CONTROL_FRAME_BYTES }
            routing {
                // For Docker and scripts: whether the node is of any use yet.
                get("/health") {
                    if (node.joined) {
                        call.respondText("joined")
                    } else {
                        call.respondText("not in a network yet", status = HttpStatusCode.ServiceUnavailable)
                    }
                }
                webSocket("/control") {
                    if (call.request.header(HttpHeaders.Origin) != null) {
                        hangUp(CloseReason(CloseReason.Codes.VIOLATED_POLICY, "not for web pages"))
                    } else {
                        serve(history = call.request.queryParameters["history"] == "true")
                    }
                }
            }
        }

    fun start() {
        node.log.listen { line ->
            synchronized(recent) {
                recent += line
                if (recent.size > HISTORY) recent.removeFirst()
            }
        }
        server.start(wait = false)
    }

    private suspend fun DefaultWebSocketServerSession.serve(history: Boolean) {
        val events = Channel<ControlEvent>(QUEUE_SIZE)

        // Leaving something out without a word could make somebody wait for it. So if the other side is too slow to read
        // everything, the connection ends.
        fun tell(event: ControlEvent) {
            if (events.trySend(event).isFailure) events.close()
        }
        if (history) synchronized(recent) { recent.toList() }.forEach { tell(LogLine(it)) }
        val stopListening = node.log.listen { tell(LogLine(it)) }
        launch {
            for (event in events) outgoing.send(Frame.Text(ControlWire.encode(event)))
            hangUp(CloseReason(CloseReason.Codes.TRY_AGAIN_LATER, "too slow to read everything"))
        }
        launch {
            var last: NodeStatus? = null
            while (true) {
                val status =
                    withContext(runtime.scope.coroutineContext.minusKey(kotlinx.coroutines.Job)) { node.status() }
                if (status != last) tell(status)
                last = status
                delay(STATUS_PAUSE_MS)
            }
        }
        try {
            while (true) {
                // Null at the end of the connection, whatever the reason is.
                val frame = incoming.receiveCatching().getOrNull() ?: break
                if (frame !is Frame.Text) continue
                val request =
                    try {
                        ControlWire.decodeRequest(frame.readText())
                    } catch (_: MalformedMessage) {
                        hangUp(CloseReason(CloseReason.Codes.NOT_CONSISTENT, "not a request"))
                        break
                    }
                when (request) {
                    AreYouThere -> tell(Alive)

                    // The node may take long to answer. Meanwhile it can receive more requests, which wait in its queue.
                    is NodeCommand -> runtime.launch {
                        val error = carryOut(request) { tell(Started(request.id)) }
                        tell(Done(request.id, error))
                    }
                }
            }
        } finally {
            stopListening()
        }
    }

    private suspend fun carryOut(request: NodeCommand, onStart: () -> Unit): String? =
        when (request) {
            is RunCommand -> runner.run(request.line, onStart = onStart)

            is SetDelay -> {
                try {
                    node.setSimulatedDelay(request.neighbour, request.milliseconds)
                    null
                } catch (e: IllegalArgumentException) {
                    e.message
                }
            }

            is Crash -> {
                crash()
                null
            }
        }

    override fun close() = server.stop(gracePeriodMillis = 100, timeoutMillis = 500)

    private companion object {
        const val QUEUE_SIZE = 20_000
        const val HISTORY = 300
        const val STATUS_PAUSE_MS = 500L
    }
}
