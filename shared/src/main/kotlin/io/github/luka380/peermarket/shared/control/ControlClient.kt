package io.github.luka380.peermarket.shared.control

import io.github.luka380.peermarket.shared.Limits
import io.github.luka380.peermarket.shared.NodeId
import io.github.luka380.peermarket.shared.protocol.AreYouThere
import io.github.luka380.peermarket.shared.protocol.ControlEvent
import io.github.luka380.peermarket.shared.protocol.ControlRequest
import io.github.luka380.peermarket.shared.protocol.ControlWire
import io.github.luka380.peermarket.shared.protocol.NodeStatus
import io.ktor.client.HttpClient
import io.ktor.client.engine.cio.CIO
import io.ktor.client.plugins.websocket.WebSockets
import io.ktor.client.plugins.websocket.webSocketSession
import io.ktor.websocket.CloseReason
import io.ktor.websocket.Frame
import io.ktor.websocket.WebSocketSession
import io.ktor.websocket.close
import io.ktor.websocket.readText
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.ChannelResult
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.selects.onTimeout
import kotlinx.coroutines.selects.select
import kotlinx.coroutines.withTimeoutOrNull
import java.io.Closeable
import java.io.IOException

/** Where the control connection of a node can be opened: at the node itself, or at a gateway in front of it. */
data class ControlAddress(val host: String, val port: Int, val path: String = "/control") {
    override fun toString(): String = "$host:$port"
}

/** An open control connection. */
class ControlSession internal constructor(private val socket: WebSocketSession, private val patienceMs: Long) {
    suspend fun send(request: ControlRequest) = socket.outgoing.send(Frame.Text(ControlWire.encode(request)))

    /**
     * The next event, or null when the node has ended the connection. If there is nothing for a while, this asks for a
     * sign of life, so that silence means something. Ktor can do that too, but when nobody answers, it closes the
     * connection, and it is a matter of luck whether this then looks as if the node had closed it.
     *
     * @throws NoSignOfLife if the connection is still there, but nobody answers at the other end any more.
     */
    suspend fun next(): ControlEvent? {
        var asked = false
        while (true) {
            val received = receiveWithin(patienceMs / 2)
            when {
                received != null -> {
                    val frame = received.getOrNull() ?: return null
                    if (frame is Frame.Text) return ControlWire.decodeEvent(frame.readText())
                }

                asked -> throw NoSignOfLife()

                else -> {
                    // If this fails, the connection has just ended, which is what is received next.
                    socket.outgoing.trySend(Frame.Text(ControlWire.encode(AreYouThere)))
                    asked = true
                }
            }
        }
    }

    /** Unlike `withTimeoutOrNull`, this never loses a frame that arrives at the last moment. */
    @OptIn(ExperimentalCoroutinesApi::class)
    private suspend fun receiveWithin(limitMs: Long): ChannelResult<Frame>? =
        select {
            socket.incoming.onReceiveCatching { it }
            onTimeout(limitMs) { null }
        }
}

/** The process at the other end is frozen, or its machine cannot be reached any more. */
class NoSignOfLife : IOException("no sign of life")

/** Says why the connection ends. Gives up if nobody listens any more, because Ktor would wait forever. */
suspend fun WebSocketSession.hangUp(reason: CloseReason) {
    withTimeoutOrNull(GOODBYE_LIMIT_MS) { close(reason) }
}

private const val GOODBYE_LIMIT_MS = 1_000L

/**
 * Talks to the control connections of running nodes. A command may take as long as it needs. But a node that shows no
 * sign of life for [patienceMs] is given up: an open connection alone does not mean that anybody is there.
 */
class ControlClient(private val patienceMs: Long = 10_000) : Closeable {
    val http = HttpClient(CIO) { install(WebSockets) { maxFrameSize = Limits.MAX_PEER_FRAME_BYTES } }

    /**
     * Opens a connection for [block]. With [history], the node first repeats its latest lines.
     *
     * @throws IOException if nobody answers, or something other than a node does.
     */
    suspend fun open(address: ControlAddress, history: Boolean = false, block: suspend ControlSession.() -> Unit) {
        try {
            val socket = connect(address, history)
            try {
                ControlSession(socket, patienceMs).block()
            } finally {
                socket.cancel()
            }
        } catch (e: IOException) {
            throw e
        } catch (e: Exception) {
            // Ktor also reports the end of a connection as a cancellation, which is not one of the caller.
            currentCoroutineContext().ensureActive()
            throw IOException("there is no PeerMarket node at $address", e)
        }
    }

    /**
     * Opens a raw connection, which the caller has to cancel. The function `webSocket` of Ktor would do that itself, but
     * it first says goodbye, and waits forever if the other side has gone at the wrong moment.
     */
    suspend fun connect(address: ControlAddress, history: Boolean): WebSocketSession =
        withTimeoutOrNull(patienceMs) {
            http.webSocketSession(host = address.host, port = address.port, path = "${address.path}?history=$history")
        } ?: throw NoSignOfLife()

    /** Asks a node for its status. Returns null if it does not answer in time. */
    suspend fun status(address: ControlAddress): NodeStatus? =
        withTimeoutOrNull(STATUS_LIMIT_MS) {
            var status: NodeStatus? = null
            try {
                open(address) {
                    while (status == null) status = (next() ?: break) as? NodeStatus
                }
            } catch (_: IOException) {
                // Not there, or not a node. The caller sees both as no answer.
            }
            status
        }

    /** Finds all nodes by asking the ones at [seeds] for their neighbours, those for theirs, and so on. */
    suspend fun explore(seeds: Collection<ControlAddress>): Map<NodeId, NodeStatus> {
        val found = HashMap<NodeId, NodeStatus>()
        val visited = HashSet<ControlAddress>()
        var next = seeds.toSet()
        while (next.isNotEmpty()) {
            visited += next
            val statuses = coroutineScope { next.map { async { status(it) } }.awaitAll().filterNotNull() }
            statuses.associateByTo(found) { it.self.id }
            val neighbours = statuses.flatMap { it.neighbours }.map { it.peer }.filter { it.controlPort > 0 }
            next = neighbours.map { ControlAddress(it.controlHost, it.controlPort) }.toSet() - visited
        }
        return found
    }

    override fun close() = http.close()

    private companion object {
        const val STATUS_LIMIT_MS = 2_500L
    }
}
