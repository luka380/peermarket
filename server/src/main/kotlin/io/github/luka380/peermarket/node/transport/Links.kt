package io.github.luka380.peermarket.node.transport

import io.github.luka380.peermarket.node.NodeRuntime
import io.github.luka380.peermarket.node.log.EventLog
import io.github.luka380.peermarket.shared.NodeId
import io.github.luka380.peermarket.shared.Peer
import io.github.luka380.peermarket.shared.protocol.Envelope
import io.github.luka380.peermarket.shared.protocol.MalformedMessage
import io.github.luka380.peermarket.shared.protocol.Wire
import io.github.luka380.peermarket.shared.protocol.isSensible
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay

/** An open connection to a neighbour, usable in both directions no matter who opened it. */
class Link internal constructor(
    val peer: Peer,
    val openedHere: Boolean,
    internal val connection: Connection,
    internal val seal: FrameSeal?,
    /** Null when the other side had not joined a network when the link was opened. */
    val network: String?,
    internal var lastHeard: Long,
) {
    /** Measured with the signs of life, null before the first answer. */
    var roundTripMs: Long? = null

    /** A neighbour that cannot keep up loses its oldest messages, instead of using up the memory of this node. */
    internal val outbox = Channel<String>(OUTBOX_SIZE, BufferOverflow.DROP_OLDEST)

    private companion object {
        const val OUTBOX_SIZE = 2_000
    }
}

/** The open connections of a node, at most one per neighbour. */
class Links(
    private val self: Peer,
    private val runtime: NodeRuntime,
    private val network: Network,
    private val handshake: Handshake,
    private val shaper: LatencyShaper,
    private val log: EventLog,
    private val onMessage: (Link, Envelope) -> Unit,
) {
    private val links = LinkedHashMap<NodeId, Link>()

    val all: Collection<Link> get() = links.values

    operator fun get(id: NodeId): Link? = links[id]

    /** Opens a link. Returns null if that is not possible, for example because another node runs at the address now. */
    suspend fun open(host: String, port: Int, expected: NodeId? = null): Link? {
        val connection = network.connect(host, port) ?: return null
        val result = handshake.call(connection)
        if (result !is Handshake.Result.Accepted || (expected != null && result.peer.id != expected)) {
            connection.close()
            (result as? Handshake.Result.Failed)?.let { log.node("no link to $host:$port: ${it.reason}") }
            return null
        }
        val link = Link(result.peer, true, connection, result.frames, result.network, runtime.now())
        return if (register(link)) link.also { runtime.launch { serve(it) } } else links[link.peer.id]
    }

    /** Asks who answers at an address, without opening a link. */
    suspend fun probe(host: String, port: Int): Peer? {
        val connection = network.connect(host, port) ?: return null
        val result = handshake.call(connection, probe = true)
        connection.close()
        return (result as? Handshake.Result.Accepted)?.peer
    }

    /** Serves a connection that somebody else has opened, until it ends. */
    suspend fun accept(connection: Connection) {
        try {
            val result = handshake.answer(connection)
            if (result !is Handshake.Result.Accepted || result.probe) return
            val link = Link(result.peer, false, connection, result.frames, result.network, runtime.now())
            if (register(link)) serve(link)
        } finally {
            connection.close()
        }
    }

    fun send(link: Link, envelope: Envelope) {
        val text = Wire.encode(envelope)
        val pause = shaper.nextDelay(link.peer.id)
        if (pause == 0L) {
            link.outbox.trySend(text)
        } else {
            runtime.launch {
                delay(pause)
                link.outbox.trySend(text)
            }
        }
    }

    fun close(id: NodeId) {
        links[id]?.let(::end)
        shaper.forget(id)
    }

    /**
     * Closes links on which nothing has arrived for [limitMs] although the neighbour is alive, according to messages
     * that came another way. The other side has given up such a link, and what is sent on it is lost.
     */
    fun closeOneSided(limitMs: Long, isAlive: (NodeId) -> Boolean) =
        links.values.filter { runtime.now() - it.lastHeard > limitMs && isAlive(it.peer.id) }.forEach(::end)

    fun closeAll() = links.keys.toList().forEach(::close)

    private fun register(link: Link): Boolean {
        val existing = links[link.peer.id]
        if (existing != null) {
            // Both sides may have called each other at the same time. They must agree on the link that remains.
            val inUse = runtime.now() - existing.lastHeard < STILL_IN_USE_MS
            if (inUse && existing.openedHere != link.openedHere && existing.openedHere == (self.id < link.peer.id)) {
                link.connection.close()
                return false
            }
            end(existing)
        }
        links[link.peer.id] = link
        return true
    }

    private suspend fun serve(link: Link) {
        val writer =
            runtime.launch {
                for (text in link.outbox) link.connection.send(link.seal?.seal(text) ?: text)
            }
        try {
            var malformed = 0
            while (malformed < MAX_MALFORMED) {
                val frame = link.connection.receive() ?: break
                try {
                    onFrame(link, frame)
                } catch (e: MalformedMessage) {
                    malformed++
                    log.node("ignored a malformed message from ${link.peer.id}: ${e.message}")
                }
            }
        } finally {
            writer.cancel()
            if (links[link.peer.id] === link) end(link) else link.connection.close()
        }
    }

    private fun onFrame(link: Link, frame: String) {
        val text = if (link.seal == null) frame else link.seal.open(frame) ?: throw malformed("wrong code")
        val envelope = Wire.decodeEnvelope(text)
        if (!envelope.message.isSensible()) throw malformed(envelope.message::class.simpleName.orEmpty())
        link.lastHeard = runtime.now()
        onMessage(link, envelope)
    }

    private fun malformed(what: String) = MalformedMessage(what, null)

    private fun end(link: Link) {
        links.remove(link.peer.id, link)
        link.outbox.close()
        link.connection.close()
    }

    private companion object {
        const val STILL_IN_USE_MS = 2_000
        const val MAX_MALFORMED = 10
    }
}
