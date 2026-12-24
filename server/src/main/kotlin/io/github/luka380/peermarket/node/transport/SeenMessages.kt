package io.github.luka380.peermarket.node.transport

import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock

/**
 * Bounded in-memory set of `(msgId, fromNodeId)` pairs we've already handled.
 * Used as an idempotency filter so that the same logical message arriving via
 * different routing paths (or a retransmit) gets the body-processing skipped.
 *
 * The (msgId, from) tuple is the right key: PING / HELLO each have unique
 * msgIds per send so they are never collapsed; SEARCH_RESULT keeps every
 * replica's reply because each carries the same msgId but a different `from`.
 *
 * Eviction is LRU: when full, drop the oldest entry.
 */
class SeenMessages(private val capacity: Int = 8_192) {

    private val set = LinkedHashSet<String>(capacity)
    private val lock = ReentrantLock()

    /** Returns `true` if [key] was already in the set; otherwise records it and returns `false`. */
    fun seenOrRecord(key: String): Boolean = lock.withLock {
        // Move-to-end on re-touch so older entries get evicted first.
        if (!set.remove(key)) {
            if (set.size >= capacity) {
                val it = set.iterator(); it.next(); it.remove()
            }
            set.add(key); false
        } else {
            set.add(key); true
        }
    }

    /** Compose a (msgId, fromNodeId) key. Empty `from` collapses to msgId only. */
    companion object {
        fun key(msgId: String, fromNodeId: String): String =
            if (fromNodeId.isEmpty()) msgId else "$msgId@$fromNodeId"
    }
}
