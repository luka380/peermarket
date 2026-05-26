package org.example.peermarket.node.topology

import org.example.peermarket.shared.id.NodeId
import java.util.concurrent.locks.ReentrantReadWriteLock
import kotlin.concurrent.read
import kotlin.concurrent.write

class FingerTable(val self: Peer) {

    data class Peer(val nodeId: NodeId, val host: String, val port: Int, val ringKey: ULong)

    private val slots = arrayOfNulls<Peer>(SLOT_COUNT)
    private val byId = HashMap<NodeId, Peer>()
    private val lock = ReentrantReadWriteLock()

    fun upsert(peer: Peer) = lock.write {
        if (peer.nodeId == self.nodeId) return@write
        byId[peer.nodeId] = peer
        for (i in 0 until SLOT_COUNT) {
            val target = self.ringKey + (1UL shl i)
            slots[i] = byId.values.minByOrNull { RingKey.forwardDistance(target, it.ringKey) }
        }
    }

    fun remove(nodeId: NodeId) = lock.write {
        if (byId.remove(nodeId) == null) return@write
        for (i in 0 until SLOT_COUNT) {
            if (slots[i]?.nodeId == nodeId) slots[i] = null
        }
        for (i in 0 until SLOT_COUNT) {
            if (slots[i] == null && byId.isNotEmpty()) {
                val target = self.ringKey + (1UL shl i)
                slots[i] = byId.values.minByOrNull { RingKey.forwardDistance(target, it.ringKey) }
            }
        }
    }

    fun successor(): Peer? = lock.read { slots[0] }

    /** Standard Chord lookup: nearest peer that precedes [target] on the ring. */
    fun closestPrecedingFinger(target: ULong): Peer? = lock.read {
        for (i in SLOT_COUNT - 1 downTo 0) {
            val p = slots[i] ?: continue
            if (RingKey.betweenClockwise(p.ringKey, start = self.ringKey, endInclusive = target - 1UL)) {
                return p
            }
        }
        null
    }

    /** All known peers — deduplicated, for [SYS-NEIGHBORS]. */
    fun neighbors(): List<Peer> = lock.read { byId.values.toList() }

    companion object { const val SLOT_COUNT = 64 }
}
