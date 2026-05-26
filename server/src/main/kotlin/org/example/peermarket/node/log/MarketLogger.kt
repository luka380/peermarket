package org.example.peermarket.node.log

import org.example.peermarket.shared.id.ItemId
import org.example.peermarket.shared.id.NodeId

/**
 * Emits the standardized `[…]` log lines
 * Every method here corresponds to exactly one
 * tag — no other call site is allowed to print these tags.
 *
 * Output goes to stdout so the testing script can grep for it; the
 * regular logback logger handles debug/trace separately.
 */
object MarketLogger {
    fun neighbors(myId: NodeId, neighbors: List<NodeId>) {
        line("[SYS-NEIGHBORS] my_id:${myId.value} neighbors:${neighbors.joinToString(",") { it.value }}")
    }
    fun weakFail(node: NodeId)   = line("[SYS-WEAK-FAIL] node:${node.value}")
    fun strongFail(node: NodeId) = line("[SYS-STRONG-FAIL] node:${node.value}")
    fun backupTakeover(deadNode: NodeId, itemIds: List<ItemId>) {
        line("[SYS-BACKUP-TAKEOVER] node:${deadNode.value} item_ids:${itemIds.joinToString(",") { it.value }}")
    }
    fun marketList(itemId: ItemId, name: String, qty: Int) {
        line("[MARKET-LIST] item_id:${itemId.value} name:\"$name\" qty:$qty")
    }
    fun searchResult(itemId: ItemId, name: String, qty: Int, ownerId: NodeId) {
        line("[MARKET-SEARCH-RESULT] item_id:${itemId.value} name:\"$name\" qty:$qty owner_id:${ownerId.value}")
    }
    fun notification(publisher: NodeId, itemId: ItemId) {
        line("[MARKET-NOTIFICATION] node:${publisher.value} posted item_id:${itemId.value}")
    }
    fun mutexRequest(itemId: ItemId)  = line("[MUTEX-REQUEST] item_id:${itemId.value}")
    fun mutexAcquired()               = line("[MUTEX-ACQUIRED]")
    fun mutexReleased()               = line("[MUTEX-RELEASED]")
    fun buySuccess(itemId: ItemId, bought: Int, remaining: Int) {
        line("[MARKET-BUY-SUCCESS] item_id:${itemId.value} qty_bought:$bought remaining_qty:$remaining")
    }
    fun buyFailOutOfStock(itemId: ItemId) {
        line("[MARKET-BUY-FAIL] item_id:${itemId.value} reason:OUT_OF_STOCK")
    }

    internal fun boot(msg: String) = line("[NODE-BOOT] $msg")

    private fun line(s: String) = println(s)
}
