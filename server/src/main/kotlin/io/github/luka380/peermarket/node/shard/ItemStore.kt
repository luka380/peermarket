package io.github.luka380.peermarket.node.shard

import java.util.concurrent.ConcurrentHashMap
import io.github.luka380.peermarket.shared.id.ItemId
import io.github.luka380.peermarket.shared.id.NodeId

data class StoredItem(
    val id: ItemId,
    val name: String,
    val qty: Int,
    val ownerId: NodeId,
    val epoch: Long,
    val lamport: Long,
) {
    fun versionGreaterThan(other: StoredItem): Boolean =
        epoch > other.epoch || (epoch == other.epoch && lamport > other.lamport)
}

/**
 * Per-node store of all items this node holds (as primary or follower).
 * Thread-safe via [ConcurrentHashMap.compute].
 */
class ItemStore {

    private val items = ConcurrentHashMap<ItemId, StoredItem>()

    /** Last-write-wins by (epoch, lamport). Returns the winner after the merge. */
    fun upsert(item: StoredItem): StoredItem =
        items.compute(item.id) { _, prev ->
            if (prev == null || item.versionGreaterThan(prev)) item else prev
        }!!

    /** Unconditionally overwrites the stored item, bypassing version checks. */
    fun forceUpsert(item: StoredItem) {
        items[item.id] = item
    }

    fun get(id: ItemId): StoredItem? = items[id]

    fun snapshot(): List<StoredItem> = items.values.toList()

    fun remove(id: ItemId): StoredItem? = items.remove(id)
}
