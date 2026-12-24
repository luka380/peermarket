package io.github.luka380.peermarket.shared.proto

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
    /** Optional: the node's GUI /control port. 0 if not advertised. */
    val controlPort: Int = 0,
    /** Optional: GUI-routable host (defaults to listenHost). */
    val controlHost: String = "",
) : Body

@Serializable
data class WelcomeBody(
    val nodeId: String,
    val listenHost: String,
    val listenPort: Int,
    val ringKey: ULong,
    val knownPeers: List<KnownPeer>,
    val controlPort: Int = 0,
    val controlHost: String = "",
) : Body

@Serializable
data class KnownPeer(
    val nodeId: String, val host: String, val port: Int, val ringKey: ULong,
    val controlPort: Int = 0,
    val controlHost: String = "",
)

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
data class DirectoryEntry(
    val nodeId: String, val host: String, val port: Int,
    val controlPort: Int = 0, val controlHost: String = "",
    val ringKey: ULong = 0UL,
)

@Serializable
data class MembershipGossipBody(
    val epoch: Long,
    val lamport: Long,
    val entries: List<MembershipEntry>,
    /** Full nodeId → address map known to the sender. Receiver populates its
     *  own Directory so it can dial any node by id, not just direct neighbors. */
    val directory: List<DirectoryEntry> = emptyList(),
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
data class SearchQueryBody(
    val query: String,
    /** Originator address — included so any node reached via forwarding can
     *  reply directly without reverse-path routing. Defaults preserve binary
     *  compatibility with tests that don't set them. */
    val originatorNodeId: String = "",
    val originatorHost: String = "",
    val originatorPort: Int = 0,
) : Body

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

object MutexFrameType {
    const val LOCK_REQUEST = "LOCK_REQUEST"
    const val LOCK_REPLY   = "LOCK_REPLY"
    const val BUY_COMMIT   = "BUY_COMMIT"
}

@Serializable
data class LockRequestBody(
    val itemId: String,
    val buyerId: String,
    val requestTs: Long,
    val requestedQty: Int,
) : Body

@Serializable
data class LockReplyBody(
    val itemId: String,
    val buyerId: String,
    val requestTs: Long,
    val currentQty: Int,
    val itemEpoch: Long,
    val itemLamport: Long,
    val itemName: String,
    val itemOwnerId: String,
) : Body

@Serializable
data class BuyCommitBody(
    val itemId: String,
    val buyerId: String,
    val requestTs: Long,
    val accepted: Boolean,
    val newQty: Int,
    val newEpoch: Long,
    val newLamport: Long,
) : Body

object ControlFrameType {
    const val ATTACH               = "ATTACH"
    const val SNAPSHOT             = "SNAPSHOT"
    const val EVENT                = "EVENT"
    const val CMD_LIST_ITEM        = "CMD_LIST_ITEM"
    const val CMD_SEARCH           = "CMD_SEARCH"
    const val CMD_SUBSCRIBE        = "CMD_SUBSCRIBE"
    const val CMD_BUY              = "CMD_BUY"
    const val CMD_STOP             = "CMD_STOP"
    const val SET_SIMULATED_LATENCY = "SET_SIMULATED_LATENCY"
    const val SET_SETTING          = "SET_SETTING"
    const val GET_SETTINGS         = "GET_SETTINGS"
    const val SETTINGS_SNAPSHOT    = "SETTINGS_SNAPSHOT"
    const val KILL                 = "KILL"
}

@Serializable
data class ControlPeerView(
    val nodeId: String, val host: String, val port: Int,
    val ringKey: ULong, val rttMs: Int, val simulatedMs: Int,
    /** The peer's /control WebSocket port. 0 if unknown. */
    val controlPort: Int = 0,
    /** GUI-routable host (defaults to [host]). */
    val controlHost: String = "",
)

@Serializable
data class SnapshotBody(
    val selfNodeId: String, val selfHost: String, val selfPort: Int,
    val neighbors: List<ControlPeerView>,
    val items: Int,
    val selfControlPort: Int = 0,
    val selfControlHost: String = "",
) : Body

@Serializable
data class EventBody(val line: String) : Body

@Serializable data class CmdListItemBody(val name: String, val qty: Int) : Body
@Serializable data class CmdSearchBody(val name: String) : Body
@Serializable data class CmdSubscribeBody(val host: String, val port: Int) : Body
@Serializable data class CmdBuyBody(val itemId: String, val qty: Int) : Body

@Serializable
data class SetSimulatedLatencyBody(val peerKey: String, val latencyMs: Int) : Body

@Serializable data class SetSettingBody(val key: String, val value: String) : Body
@Serializable data class SettingsSnapshotBody(val settings: Map<String, String>) : Body
