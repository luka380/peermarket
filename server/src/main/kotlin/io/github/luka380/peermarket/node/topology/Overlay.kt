package io.github.luka380.peermarket.node.topology

import io.github.luka380.peermarket.node.NodeRuntime
import io.github.luka380.peermarket.node.transport.Link
import io.github.luka380.peermarket.node.transport.Links
import io.github.luka380.peermarket.shared.LamportClock
import io.github.luka380.peermarket.shared.NodeId
import io.github.luka380.peermarket.shared.Peer
import io.github.luka380.peermarket.shared.Ring
import io.github.luka380.peermarket.shared.protocol.Envelope
import io.github.luka380.peermarket.shared.protocol.Find
import io.github.luka380.peermarket.shared.protocol.Found
import io.github.luka380.peermarket.shared.protocol.Message
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/** An answer to a question that was put to several nodes. */
class Answer(val from: NodeId, val message: Message)

/**
 * Sends messages to any node, along the links of the nodes in between. Every node passes a message on to the neighbour
 * that is closest before its destination.
 */
class Overlay(
    private val self: Peer,
    private val runtime: NodeRuntime,
    private val clock: LamportClock,
    private val links: Links,
    private val table: RoutingTable,
    private val onHeard: (NodeId) -> Unit,
    private val handle: suspend (NodeId, Message) -> Message?,
) {
    private var lastId = 0L
    private val waiting = HashMap<Long, CompletableDeferred<Envelope>>()

    /** Requests that this node is just working on. Repeated ones get the same answer when it is ready. */
    private val inWork = HashSet<Pair<NodeId, Long>>()

    /** Sends a request, repeats it while there is no answer, and gives up after [timeoutMs]. */
    suspend fun ask(to: NodeId, message: Message, timeoutMs: Long = TIMEOUT_MS): Message? =
        if (to == self.id) {
            handle(self.id, message)
        } else {
            exchange(envelope(to, Ring.keyOf(to.value), message), timeoutMs)?.message
        }

    /** Asks all of [targets] at once and returns as soon as [enough] says so, or all have answered or timed out. */
    suspend fun askAll(
        targets: Collection<NodeId>,
        message: Message,
        timeoutMs: Long = TIMEOUT_MS,
        enough: (List<Answer>) -> Boolean = { false },
    ): List<Answer> =
        coroutineScope {
            val results = Channel<Answer?>(Channel.UNLIMITED)
            val questions =
                targets.map { launch { results.send(ask(it, message, timeoutMs)?.let { reply -> Answer(it, reply) }) } }
            val answers = ArrayList<Answer>()
            for (i in targets.indices) {
                results.receive()?.let(answers::add)
                if (enough(answers)) break
            }
            questions.forEach { it.cancel() }
            answers
        }

    /** Finds the node that is responsible for a ring position. */
    suspend fun find(key: ULong): Found? =
        if (table.isResponsibleFor(key)) {
            handle(self.id, Find(key)) as? Found
        } else {
            exchange(envelope(null, key, Find(key)), TIMEOUT_MS)?.message as? Found
        }

    /** Sends a message that needs no answer. */
    fun tell(to: NodeId, message: Message) = forward(envelope(to, Ring.keyOf(to.value), message))

    fun receive(link: Link, envelope: Envelope) {
        when {
            envelope.to == self.id ||
                (envelope.to == null && (envelope.arrived || table.isResponsibleFor(envelope.key))) -> {
                deliver(envelope)
            }

            envelope.hops < MAX_HOPS -> forward(envelope)
        }
        onHeard(link.peer.id)
    }

    private suspend fun exchange(request: Envelope, timeoutMs: Long): Envelope? {
        val answer = CompletableDeferred<Envelope>()
        waiting[request.id] = answer
        try {
            return withTimeoutOrNull(timeoutMs) {
                var reply: Envelope? = null
                while (reply == null) {
                    forward(request)
                    reply = withTimeoutOrNull(REPEAT_MS) { answer.await() }
                }
                reply
            }
        } finally {
            waiting -= request.id
        }
    }

    private fun deliver(envelope: Envelope) {
        clock.observe(envelope.lamport)
        onHeard(envelope.from)
        if (envelope.replyTo != null && waiting[envelope.replyTo]?.complete(envelope) == true) return
        val request = envelope.from to envelope.id
        if (!inWork.add(request)) return
        runtime.launch {
            val reply =
                try {
                    handle(envelope.from, envelope.message).let {
                        if (it is Found) it.copy(hops = envelope.hops) else it
                    }
                } finally {
                    inWork -= request
                }
            if (reply != null) {
                forward(envelope(envelope.from, Ring.keyOf(envelope.from.value), reply, replyTo = envelope.id))
            }
        }
    }

    private fun forward(envelope: Envelope) {
        val direct = envelope.to?.let { links[it] }
        val next = direct ?: table.nextHop(envelope.key)
        when {
            next != null -> links.send(next, envelope.copy(hops = envelope.hops + 1))

            // Nobody is between this node and the position, so the next node on the ring is responsible for it.
            envelope.to == null -> {
                table.successor?.let { links[it.id] }?.let {
                    links.send(it, envelope.copy(hops = envelope.hops + 1, arrived = true))
                }
            }
        }
    }

    private fun envelope(to: NodeId?, key: ULong, message: Message, replyTo: Long? = null) =
        Envelope(++lastId, self.id, to, key, clock.tick(), message, replyTo = replyTo)

    companion object {
        const val TIMEOUT_MS = 4_000L
        const val REPEAT_MS = 1_000L

        /** Only reached when nodes disagree about the ring for a moment. */
        const val MAX_HOPS = 64
    }
}
