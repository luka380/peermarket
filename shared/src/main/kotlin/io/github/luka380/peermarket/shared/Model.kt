package io.github.luka380.peermarket.shared

import kotlinx.serialization.Serializable

/** How to reach a node. [controlHost] and [controlPort] are where the desktop app can connect, if anywhere. */
@Serializable
data class Peer(
    val id: NodeId,
    val host: String,
    val port: Int,
    val controlHost: String = host,
    val controlPort: Int = 0,
) {
    /** Position on the ring. Remembered, because every step of every message needs it. */
    val key: ULong by lazy(LazyThreadSafetyMode.PUBLICATION) { Ring.keyOf(id.value) }
}

/**
 * Orders the attempts to change a listing. The epoch comes first, so an attempt made under an older replica group
 * always loses against one made under a newer group.
 */
@Serializable
data class Ballot(val epoch: Long, val round: Long, val node: NodeId) : Comparable<Ballot> {
    override fun compareTo(other: Ballot): Int = compareValuesBy(this, other, { it.epoch }, { it.round }, { it.node })

    companion object {
        val ZERO = Ballot(0, 0, NodeId(""))
    }
}

/** A purchase that has been applied. [time] is when it was requested, and tells a repeated attempt from a new one. */
@Serializable
data class Purchase(val time: Long, val quantity: Int, val remaining: Int)

/** The replicated value of one listing. */
@Serializable
data class Listing(
    val id: ItemId,
    val name: String,
    val remaining: Int,
    val sold: Long,
    val owner: Peer,
    /** Tells a repeated attempt to list from a second listing with the same id. */
    val origin: String,
    /** The latest purchase of every buyer that may still ask whether it went through. */
    val purchases: Map<NodeId, Purchase> = emptyMap(),
    /** Purchases up to this time may have been removed from [purchases] to keep it small. */
    val forgottenUpTo: Long = 0,
) {
    fun isValid(): Boolean =
        Limits.isIdentifier(id.value) && Limits.isName(name) && remaining in 0..Limits.MAX_QUANTITY && sold >= 0
}

/** A buyer's place in the queue for a listing: earlier time first, and the id decides between equal times. */
@Serializable
data class Ticket(val time: Long, val buyer: NodeId) : Comparable<Ticket> {
    override fun compareTo(other: Ticket): Int = compareValuesBy(this, other, { it.time }, { it.buyer })
}

/** The nodes that hold one shard. Successive groups of the same shard have increasing epochs. */
@Serializable
data class ShardGroup(val shard: Int, val epoch: Long, val members: List<Peer>) {
    val majority: Int get() = members.size / 2 + 1

    operator fun contains(id: NodeId): Boolean = members.any { it.id == id }
}

object Shards {
    const val COUNT = 64

    fun of(item: ItemId): Int = (Ring.keyOf(item.value) % COUNT.toULong()).toInt()

    /** Shards are spread evenly around the ring. The nodes that follow this position hold the shard. */
    fun position(shard: Int): ULong = shard.toULong() * (ULong.MAX_VALUE / COUNT.toULong() + 1UL)
}
