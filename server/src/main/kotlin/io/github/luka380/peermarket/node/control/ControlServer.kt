package io.github.luka380.peermarket.node.control

import io.github.luka380.peermarket.node.MarketNode
import io.github.luka380.peermarket.node.NodeRuntime
import io.github.luka380.peermarket.node.cli.CommandRunner
import io.github.luka380.peermarket.shared.Limits
import io.github.luka380.peermarket.shared.protocol.ControlEvent
import io.github.luka380.peermarket.shared.protocol.ControlRequest
import io.github.luka380.peermarket.shared.protocol.ControlWire
import io.github.luka380.peermarket.shared.protocol.Crash
import io.github.luka380.peermarket.shared.protocol.Done
import io.github.luka380.peermarket.shared.protocol.LogLine
import io.github.luka380.peermarket.shared.protocol.MalformedMessage
import io.github.luka380.peermarket.shared.protocol.NodeStatus
import io.github.luka380.peermarket.shared.protocol.RunCommand
import io.github.luka380.peermarket.shared.protocol.SetDelay
import io.ktor.http.HttpHeaders
import io.ktor.server.application.install
import io.ktor.server.engine.embeddedServer
import io.ktor.server.netty.Netty
import io.ktor.server.request.header
import io.ktor.server.routing.routing
import io.ktor.server.websocket.DefaultWebSocketServerSession
import io.ktor.server.websocket.WebSockets
import io.ktor.server.websocket.webSocket
import io.ktor.websocket.CloseReason
import io.ktor.websocket.Frame
import io.ktor.websocket.close
import io.ktor.websocket.readText
import kotlinx.coroutines.channels.BufferOverflow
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
                webSocket("/control") {
                    if (call.request.header(HttpHeaders.Origin) != null) {
                        close(CloseReason(CloseReason.Codes.VIOLATED_POLICY, "not for web pages"))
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
        val events = Channel<ControlEvent>(QUEUE_SIZE, BufferOverflow.DROP_OLDEST)
        if (history) synchronized(recent) { recent.toList() }.forEach { events.trySend(LogLine(it)) }
        val stopListening = node.log.listen { events.trySend(LogLine(it)) }
        launch { for (event in events) outgoing.send(Frame.Text(ControlWire.encode(event))) }
        launch {
            var last: NodeStatus? = null
            while (true) {
                val status =
                    withContext(runtime.scope.coroutineContext.minusKey(kotlinx.coroutines.Job)) { node.status() }
                if (status != last) events.send(status)
                last = status
                delay(STATUS_PAUSE_MS)
            }
        }
        try {
            for (frame in incoming) {
                if (frame !is Frame.Text) continue
                val request =
                    try {
                        ControlWire.decodeRequest(frame.readText())
                    } catch (_: MalformedMessage) {
                        close(CloseReason(CloseReason.Codes.NOT_CONSISTENT, "not a request"))
                        break
                    }
                // The node may take long to answer. Meanwhile it can receive more requests, which wait in its queue.
                runtime.launch { events.send(Done(request.id, carryOut(request))) }
            }
        } finally {
            stopListening()
        }
    }

    private suspend fun carryOut(request: ControlRequest): String? =
        when (request) {
            is RunCommand -> runner.run(request.line)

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
        const val QUEUE_SIZE = 2_000
        const val HISTORY = 300
        const val STATUS_PAUSE_MS = 500L
    }
}
