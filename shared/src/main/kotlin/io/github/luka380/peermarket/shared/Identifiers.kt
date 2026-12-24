package io.github.luka380.peermarket.shared

import kotlinx.serialization.Serializable
import java.security.MessageDigest

/**
 * Name of one running node. A node that is restarted gets a new id, because it has lost its memory and must not be
 * mistaken for the member that once made promises to the others.
 */
@JvmInline
@Serializable
value class NodeId(val value: String) : Comparable<NodeId> {
    override fun compareTo(other: NodeId): Int = value.compareTo(other.value)

    override fun toString(): String = value
}

/** Id of a listing, chosen by the seller. */
@JvmInline
@Serializable
value class ItemId(val value: String) : Comparable<ItemId> {
    override fun compareTo(other: ItemId): Int = value.compareTo(other.value)

    override fun toString(): String = value
}

/** Positions on the 64-bit ring on which nodes and shards are placed. */
object Ring {
    fun keyOf(text: String): ULong {
        val digest = MessageDigest.getInstance("SHA-256").digest(text.toByteArray())
        return digest.take(8).fold(0UL) { key, byte -> (key shl 8) or byte.toUByte().toULong() }
    }

    /** How far one has to go clockwise to get from [from] to [to]. */
    fun distance(from: ULong, to: ULong): ULong = to - from

    /** True when [key] lies on the clockwise arc from [start], exclusive, to [end], inclusive. */
    fun inArc(key: ULong, start: ULong, end: ULong): Boolean =
        start == end || (key != start && distance(start, key) <= distance(start, end))
}
