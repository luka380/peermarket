package io.github.luka380.peermarket.shared.protocol

import io.github.luka380.peermarket.shared.NodeId
import io.github.luka380.peermarket.shared.Peer
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json

/**
 * One message on its way through the ring. It is addressed to a node, or, when [to] is null, to whichever node is
 * responsible for the position [key].
 */
@Serializable
data class Envelope(
    val id: Long,
    val from: NodeId,
    val to: NodeId?,
    val key: ULong,
    val lamport: Long,
    val message: Message,
    val hops: Int = 0,
    /** The id of the request that this answers. */
    val replyTo: Long? = null,
    /** Set by the node just before the position [key]: the receiver is responsible for it. */
    val arrived: Boolean = false,
)

/** The first frames of a connection, before any [Envelope]. See `Handshake` in the server. */
@Serializable
sealed interface Greeting

@Serializable
@SerialName("HELLO")
data class Hello(
    val version: Int,
    val peer: Peer,
    val network: String?,
    val nonce: String,
    /** The caller only wants to know who answers, and closes the connection afterwards. */
    val probe: Boolean,
) : Greeting

@Serializable
@SerialName("WELCOME")
data class Welcome(val peer: Peer, val network: String?, val nonce: String, val proof: String) : Greeting

@Serializable
@SerialName("CONFIRM")
data class Confirm(val proof: String) : Greeting

@Serializable
@SerialName("REJECTED")
data class Rejected(val reason: String) : Greeting

object Wire {
    const val VERSION = 2

    private val json = Json

    fun encode(envelope: Envelope): String = json.encodeToString(envelope)

    fun encode(greeting: Greeting): String = json.encodeToString(greeting)

    fun decodeEnvelope(text: String): Envelope = parse { json.decodeFromString<Envelope>(text) }

    fun decodeGreeting(text: String): Greeting = parse { json.decodeFromString<Greeting>(text) }

    /** Reports everything that is wrong with a text, also values that do not fit together, in the same way. */
    internal fun <T> parse(block: () -> T): T =
        try {
            block()
        } catch (e: IllegalArgumentException) {
            throw MalformedMessage(e.message.orEmpty().lineSequence().first(), e)
        }
}

class MalformedMessage(message: String, cause: Throwable?) : SerializationException(message, cause)
