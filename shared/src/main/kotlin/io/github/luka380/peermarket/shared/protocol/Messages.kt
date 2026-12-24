package io.github.luka380.peermarket.shared.protocol

import io.github.luka380.peermarket.shared.Ballot
import io.github.luka380.peermarket.shared.ItemId
import io.github.luka380.peermarket.shared.Listing
import io.github.luka380.peermarket.shared.NodeId
import io.github.luka380.peermarket.shared.Peer
import io.github.luka380.peermarket.shared.ShardGroup
import io.github.luka380.peermarket.shared.Ticket
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/**
 * Everything nodes say to each other after the handshake. Requests may arrive late, twice, in another order or not at
 * all, so handling one a second time must have no further effect.
 */
@Serializable
sealed interface Message

/** Confirms a request that has no other answer. */
@Serializable
@SerialName("OK")
data object Ok : Message

// ---- Ring and failure detection ----

@Serializable
@SerialName("PING")
data class Ping(val sentAt: Long) : Message

@Serializable
@SerialName("PONG")
data class Pong(val sentAt: Long) : Message

/** Exchanges known nodes, and which replica groups are known, with a neighbour. */
@Serializable
@SerialName("EXCHANGE")
data class Exchange(val known: List<Peer>, val epochs: List<Long>) : Message

@Serializable
@SerialName("EXCHANGE_REPLY")
data class ExchangeReply(
    /** Nodes close to the one that asked. */
    val known: List<Peer>,
    val successors: List<Peer>,
    val predecessor: Peer?,
    val groups: List<ShardGroup>,
    val epochs: List<Long>,
) : Message

/** Travels to the node responsible for a ring position, which is the first node at or after it. */
@Serializable
@SerialName("FIND")
data class Find(val key: ULong) : Message

/** [nodes] are the responsible node and the ones that follow it, [hops] how far the question travelled. */
@Serializable
@SerialName("FOUND")
data class Found(val nodes: List<Peer>, val hops: Int) : Message

@Serializable
@SerialName("WITNESS_REQUEST")
data class WitnessRequest(val suspect: Peer) : Message

@Serializable
@SerialName("WITNESS_REPLY")
data class WitnessReply(val alive: Boolean) : Message

/** Sent before a node leaves in an orderly way, so that nobody has to suspect it first. */
@Serializable
@SerialName("BYE")
data object Bye : Message

/**
 * The bootstrap server should hear from the network again. Passed on along the ring, from its start to the first node
 * that uses a bootstrap server.
 */
@Serializable
@SerialName("RENEW_CONTACT")
data object RenewContact : Message

// ---- Replica groups ----

/** Asks whether a node could become a member of a group. One that is about to stop, or cannot be reached, could not. */
@Serializable
@SerialName("CAN_HOLD")
data object CanHold : Message

@Serializable
@SerialName("GROUPS")
data class Groups(val groups: List<ShardGroup>) : Message

/** First step of a change: asks a replica for its value and for the promise to ignore older attempts. */
@Serializable
@SerialName("PREPARE")
data class Prepare(val shard: Int, val item: ItemId, val ballot: Ballot) : Message

@Serializable
@SerialName("PROMISE")
data class Promise(
    val accepted: StoredListing?,
    /** Buyers that already know the result of their purchases up to the given time. */
    val informed: Map<NodeId, Long>,
) : Message

/** Second step of a change. The change has happened once a majority of the group has accepted it. */
@Serializable
@SerialName("ACCEPT")
data class Accept(val shard: Int, val value: StoredListing) : Message

/** A listing together with the attempt that wrote it. */
@Serializable
data class StoredListing(val ballot: Ballot, val listing: Listing)

@Serializable
@SerialName("REFUSED")
data class Refused(
    val reason: Refusal,
    /** The newest attempt this replica has promised to respect. */
    val promised: Ballot? = null,
    /** The newest group this replica knows. */
    val group: ShardGroup? = null,
) : Message

@Serializable
enum class Refusal { OLDER_BALLOT, OTHER_GROUP, NOT_READY, SHARD_FULL, LEAVING }

/** The two steps by which the members of a group agree on the next group. */
@Serializable
@SerialName("GROUP_PREPARE")
data class GroupPrepare(val shard: Int, val ballot: Ballot) : Message

@Serializable
@SerialName("GROUP_PROMISE")
data class GroupPromise(val ballot: Ballot?, val group: ShardGroup?) : Message

@Serializable
@SerialName("GROUP_ACCEPT")
data class GroupAccept(val ballot: Ballot, val next: ShardGroup) : Message

/** Ends the work of a group: it stops accepting changes and hands out what it has stored. */
@Serializable
@SerialName("SEAL")
data class Seal(val epoch: Long, val next: ShardGroup) : Message

/** Gives a member of [group] the state it needs before it can take part. */
@Serializable
@SerialName("INSTALL")
data class Install(val state: ShardState) : Message

/** Asks for the state of a group from a member that already has it. */
@Serializable
@SerialName("STATE_REQUEST")
data class StateRequest(val shard: Int, val epoch: Long) : Message

@Serializable
@SerialName("SHARD_STATE")
data class ShardState(
    val group: ShardGroup,
    val listings: List<StoredListing>,
    val waiting: Map<ItemId, List<Waiter>> = emptyMap(),
) : Message

/** A buyer that waits for a listing, and how long ago it has last said so. */
@Serializable
data class Waiter(val ticket: Ticket, val silentMs: Long)

/** Compares what two members of the same group have stored. The key of [digests] is the shard. */
@Serializable
@SerialName("SYNC")
data class Sync(val digests: Map<Int, Digest>) : Message

@Serializable
data class Digest(val epoch: Long, val hash: Int)

/** What the asked member has in the shards that differ. */
@Serializable
@SerialName("SYNC_REPLY")
data class SyncReply(val versions: Map<Int, Map<ItemId, Ballot>>) : Message

/** Passes on listings that the receiver has missed. */
@Serializable
@SerialName("REPAIR")
data class Repair(val shard: Int, val epoch: Long, val listings: List<StoredListing>, val wanted: List<ItemId>) :
    Message

// ---- Mutual exclusion ----

/** Tells a replica that a buyer waits for a listing or uses it. Repeated for as long as that is the case. */
@Serializable
@SerialName("LOCK_ANNOUNCE")
data class LockAnnounce(val shard: Int, val epoch: Long, val item: ItemId, val ticket: Ticket) : Message

@Serializable
@SerialName("LOCK_WAITING")
data class LockWaiting(val tickets: List<Ticket>) : Message

/** Ends an announcement. The buyer also knows the results of all its purchases of the listing up to that time. */
@Serializable
@SerialName("LOCK_LEAVE")
data class LockLeave(val shard: Int, val item: ItemId, val ticket: Ticket) : Message

/** Ricart-Agrawala: one buyer asks another for permission. */
@Serializable
@SerialName("LOCK_REQUEST")
data class LockRequest(val item: ItemId, val ticket: Ticket) : Message

@Serializable
@SerialName("LOCK_REPLY")
data class LockReply(val item: ItemId, val ticket: Ticket, val granted: Boolean) : Message

// ---- Market ----

@Serializable
@SerialName("SEARCH")
data class Search(val text: String) : Message

@Serializable
@SerialName("SEARCH_REPLY")
data class SearchReply(
    /** Epoch of every shard about which this answer says something. */
    val epochs: Map<Int, Long>,
    val matches: List<StoredListing>,
    val truncated: Boolean = false,
) : Message

/** Subscribes, or continues to: asks for everything the publisher has listed after [after]. */
@Serializable
@SerialName("SUBSCRIBE")
data class Subscribe(val after: Long?) : Message

@Serializable
@SerialName("SUBSCRIBE_REPLY")
data class SubscribeReply(val latest: Long, val missed: List<Publication>) : Message

@Serializable
data class Publication(val number: Long, val item: ItemId)

@Serializable
@SerialName("NOTIFY")
data class Notify(val publication: Publication) : Message

/** An [owner] that is about to stop asks a node that holds these listings to continue to sell them. */
@Serializable
@SerialName("HAND_OVER")
data class HandOver(val owner: Peer, val items: List<ItemId>) : Message

/** Those of the listings that certainly do not belong to the previous owner any more. */
@Serializable
@SerialName("HANDED_OVER")
data class HandedOver(val items: List<ItemId>) : Message
