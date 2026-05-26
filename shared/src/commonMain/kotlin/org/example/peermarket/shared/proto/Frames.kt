package org.example.peermarket.shared.proto

import kotlinx.serialization.Serializable

/**
 * Typed bodies for [Envelope.body]. Encoded as a JsonElement when the
 * envelope itself is serialized; the receiver dispatches on
 * [Envelope.type] and decodes the body with the appropriate serializer.
 */
sealed interface Body

object FrameType {
    const val HELLO   = "HELLO"
    const val WELCOME = "WELCOME"
    const val PING    = "PING"
    const val PONG    = "PONG"
    const val BYE     = "BYE"
}

@Serializable
data class HelloBody(
    val nodeId: String,
    val listenHost: String,
    val listenPort: Int,
    val ringKey: ULong,
) : Body

@Serializable
data class WelcomeBody(
    val nodeId: String,
    val listenHost: String,
    val listenPort: Int,
    val ringKey: ULong,
    val knownPeers: List<KnownPeer>,
) : Body

@Serializable
data class KnownPeer(val nodeId: String, val host: String, val port: Int, val ringKey: ULong)

@Serializable
data class PingBody(val seq: Long) : Body

@Serializable
data class PongBody(val seq: Long, val observedLamport: Long) : Body

@Serializable
data object ByeBody : Body
