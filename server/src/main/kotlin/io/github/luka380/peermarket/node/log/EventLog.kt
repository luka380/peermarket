package io.github.luka380.peermarket.node.log

import io.github.luka380.peermarket.shared.ItemId
import io.github.luka380.peermarket.shared.Listing
import io.github.luka380.peermarket.shared.NodeId
import java.util.concurrent.CopyOnWriteArrayList

/**
 * The lines a node prints. Each starts with a tag, so scripts can follow what happens. The assignment prescribes the
 * exact form of the lines in the first part. The second part covers cases it does not mention.
 */
class EventLog {
    private val listeners = CopyOnWriteArrayList<(String) -> Unit>()

    /** Passes every line to [listener] until the returned function is called. */
    fun listen(listener: (String) -> Unit): () -> Unit {
        listeners += listener
        return { listeners -= listener }
    }

    fun neighbours(self: NodeId, neighbours: Collection<NodeId>) =
        print("[SYS-NEIGHBORS] my_id:$self neighbors:${neighbours.joinToString(",")}")

    fun weakFail(node: NodeId) = print("[SYS-WEAK-FAIL] node:$node")

    fun strongFail(node: NodeId) = print("[SYS-STRONG-FAIL] node:$node")

    fun backupTakeover(node: NodeId, items: Collection<ItemId>) =
        print("[SYS-BACKUP-TAKEOVER] node:$node item_ids:${items.joinToString(",")}")

    fun listed(item: ItemId, name: String, quantity: Int) =
        print("[MARKET-LIST] item_id:$item name:\"$name\" qty:$quantity")

    fun searchResult(listing: Listing) =
        print(
            "[MARKET-SEARCH-RESULT] item_id:${listing.id} name:\"${listing.name}\" qty:${listing.remaining} " +
                "owner_id:${listing.owner.id}",
        )

    fun notification(publisher: NodeId, item: ItemId) = print(
        "[MARKET-NOTIFICATION] node:$publisher posted item_id:$item",
    )

    fun mutexRequest(item: ItemId) = print("[MUTEX-REQUEST] item_id:$item")

    fun mutexAcquired() = print("[MUTEX-ACQUIRED]")

    fun mutexReleased() = print("[MUTEX-RELEASED]")

    fun buySuccess(item: ItemId, quantity: Int, remaining: Int) =
        print("[MARKET-BUY-SUCCESS] item_id:$item qty_bought:$quantity remaining_qty:$remaining")

    fun buyFailed(item: ItemId, reason: String) = print("[MARKET-BUY-FAIL] item_id:$item reason:$reason")

    // ---- Not in the assignment ----

    /** The purchase may or may not have happened. The node keeps asking, and prints the result once it knows it. */
    fun buyUnknown(item: ItemId, quantity: Int) = print("[MARKET-BUY-UNKNOWN] item_id:$item qty:$quantity")

    /** The buyer never got its turn, so nothing was bought. */
    fun mutexAbandoned(item: ItemId, reason: String) = print("[MUTEX-ABANDONED] item_id:$item reason:$reason")

    /** The same for a new listing. */
    fun listUnknown(item: ItemId) = print("[MARKET-LIST-UNKNOWN] item_id:$item")

    fun listFailed(item: ItemId, reason: String) = print("[MARKET-LIST-FAIL] item_id:$item reason:$reason")

    fun searchDone(text: String, results: Int, missingShards: Int) =
        print("[MARKET-SEARCH-DONE] name:\"$text\" results:$results missing_shards:$missingShards")

    fun subscribed(publisher: NodeId) = print("[MARKET-SUBSCRIBED] node:$publisher")

    fun unsubscribed(address: String) = print("[MARKET-UNSUBSCRIBED] address:$address")

    fun subscribeFailed(address: String, reason: String) =
        print("[MARKET-SUBSCRIBE-FAIL] address:$address reason:$reason")

    fun node(text: String) = print("[NODE] $text")

    fun error(text: String) = print("[ERROR] $text")

    fun print(line: String) = listeners.forEach { it(line) }
}
