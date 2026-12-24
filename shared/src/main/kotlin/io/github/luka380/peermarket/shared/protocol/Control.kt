package io.github.luka380.peermarket.shared.protocol

import io.github.luka380.peermarket.shared.NodeId
import io.github.luka380.peermarket.shared.Peer
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** What the desktop app and the `ctl` command ask of a node over its control connection. */
@Serializable
sealed interface ControlRequest

/** Something the node has to do. It tells when it is [Done] with it. */
@Serializable
sealed interface NodeCommand : ControlRequest {
    val id: Long
}

/** Runs a command exactly as if it had been typed at the node. */
@Serializable
@SerialName("RUN")
data class RunCommand(override val id: Long, val line: String) : NodeCommand

/** Sets the simulated delay of messages to one neighbour. */
@Serializable
@SerialName("SET_DELAY")
data class SetDelay(override val id: Long, val neighbour: NodeId, val milliseconds: Int) : NodeCommand

/** Ends the process at once, without telling anybody, to show what a crash does. */
@Serializable
@SerialName("CRASH")
data class Crash(override val id: Long) : NodeCommand

/** Asks for a sign of life. The node answers with [Alive] at once, no matter how long its commands take. */
@Serializable
@SerialName("ARE_YOU_THERE")
data object AreYouThere : ControlRequest

/** What a node tells whoever is attached to it. */
@Serializable
sealed interface ControlEvent

/** Sent after attaching and whenever something in it has changed. */
@Serializable
@SerialName("STATUS")
data class NodeStatus(
    val self: Peer,
    val joined: Boolean,
    val neighbours: List<NeighbourStatus>,
    /** Nodes that this one has not heard of for too long, but has not given up yet. */
    val suspects: List<Peer>,
    val successor: NodeId?,
    val predecessor: NodeId?,
    val shards: Int,
    val listingCount: Int,
    /** The first of the listings of which the node has a copy. */
    val listings: List<HeldListing>,
    val settings: Map<String, String>,
) : ControlEvent

@Serializable
data class NeighbourStatus(
    val peer: Peer,
    val suspected: Boolean,
    val roundTripMs: Long?,
    val simulatedDelayMs: Int,
)

/** A listing of which the node holds a copy. */
@Serializable
data class HeldListing(val item: String, val name: String, val remaining: Int, val owner: NodeId)

/** A line the node has printed. */
@Serializable
@SerialName("LINE")
data class LogLine(val text: String) : ControlEvent

/** The node now begins with the command with this id. The lines from here on until [Done] may belong to it. */
@Serializable
@SerialName("STARTED")
data class Started(val id: Long) : ControlEvent

/** The request with this id is finished. [error] says why it could not be carried out. */
@Serializable
@SerialName("DONE")
data class Done(val id: Long, val error: String? = null) : ControlEvent

/** The answer to [AreYouThere]. */
@Serializable
@SerialName("ALIVE")
data object Alive : ControlEvent

object ControlWire {
    private val json = Json

    fun encode(request: ControlRequest): String = json.encodeToString(request)

    fun encode(event: ControlEvent): String = json.encodeToString(event)

    fun decodeRequest(text: String): ControlRequest = Wire.parse { json.decodeFromString<ControlRequest>(text) }

    fun decodeEvent(text: String): ControlEvent = Wire.parse { json.decodeFromString<ControlEvent>(text) }
}
