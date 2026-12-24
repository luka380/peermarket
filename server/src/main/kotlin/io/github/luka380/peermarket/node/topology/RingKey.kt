package io.github.luka380.peermarket.node.topology

import net.openhft.hashing.LongHashFunction
import io.github.luka380.peermarket.shared.id.NodeId

object RingKey {

    private val xx = LongHashFunction.xx()

    fun of(id: NodeId): ULong = xx.hashChars(id.value).toULong()
    fun of(s: String):  ULong = xx.hashChars(s).toULong()

    /** Distance going clockwise (a → b) on the modular ring. */
    fun forwardDistance(a: ULong, b: ULong): ULong = b - a

    /** Returns true iff `x` lies in the half-open clockwise arc `(start, endInclusive]`. */
    fun betweenClockwise(x: ULong, start: ULong, endInclusive: ULong): Boolean {
        if (start == endInclusive) return x == endInclusive
        return if (start < endInclusive) {
            x > start && x <= endInclusive
        } else {
            x > start || x <= endInclusive
        }
    }
}
