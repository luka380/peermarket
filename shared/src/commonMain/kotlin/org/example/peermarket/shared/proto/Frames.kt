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

object ShardFrameType {
    const val MEMBERSHIP_GOSSIP = "MEMBERSHIP_GOSSIP"
    const val LIST_ITEM         = "LIST_ITEM"
    const val LIST_ITEM_ACK     = "LIST_ITEM_ACK"
    const val REPLICATE_ITEM    = "REPLICATE_ITEM"
    const val REPLICATE_ACK     = "REPLICATE_ACK"
}

@Serializable
data class MembershipEntry(val shardIndex: Int, val members: List<String>)

@Serializable
data class MembershipGossipBody(
    val epoch: Long,
    val lamport: Long,
    val entries: List<MembershipEntry>,
) : Body

@Serializable
data class ListItemBody(
    val itemId: String,
    val name: String,
    val qty: Int,
    val ownerId: String,
    val epoch: Long,
    val lamport: Long,
) : Body

@Serializable
data class ListItemAckBody(
    val itemId: String,
    val accepted: Boolean,
    val reason: String? = null,
) : Body

@Serializable
data class ReplicateItemBody(
    val itemId: String,
    val name: String,
    val qty: Int,
    val ownerId: String,
    val epoch: Long,
    val lamport: Long,
) : Body

@Serializable
data class ReplicateAckBody(
    val itemId: String,
    val epoch: Long,
    val lamport: Long,
) : Body

object MarketFrameType {
    const val SEARCH_QUERY  = "SEARCH_QUERY"
    const val SEARCH_RESULT = "SEARCH_RESULT"
    const val SUB_REGISTER  = "SUB_REGISTER"
    const val SUB_NOTIFY    = "SUB_NOTIFY"
}

@Serializable
data class SearchQueryBody(val query: String) : Body

@Serializable
data class SearchResultItem(
    val itemId: String, val name: String, val qty: Int, val ownerId: String,
    val epoch: Long, val lamport: Long,
)

@Serializable
data class SearchResultBody(val matches: List<SearchResultItem>) : Body

@Serializable
data class SubRegisterBody(val subscriberNodeId: String, val subscriberHost: String, val subscriberPort: Int) : Body

@Serializable
data class SubNotifyBody(val publisherId: String, val itemId: String) : Body

object FailureFrameType {
    const val WITNESS_REQUEST = "WITNESS_REQUEST"
    const val WITNESS_REPLY   = "WITNESS_REPLY"
}

@Serializable
data class WitnessRequestBody(val suspectNodeId: String) : Body

@Serializable
data class WitnessReplyBody(
    val suspectNodeId: String,
    val ok: Boolean,
    val staleMs: Long,
) : Body
