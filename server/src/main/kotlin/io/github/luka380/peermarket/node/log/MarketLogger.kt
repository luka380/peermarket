package io.github.luka380.peermarket.node.log

import io.github.luka380.peermarket.shared.id.ItemId
import io.github.luka380.peermarket.shared.id.NodeId

object MarketLogger {

    @Volatile internal var sink: (String) -> Unit = ::println

    fun neighbors(myId: NodeId, neighbors: List<NodeId>) =
        emit("[SYS-NEIGHBORS] my_id:${myId.value} neighbors:${neighbors.joinToString(",") { it.value }}")
    fun weakFail(node: NodeId)   = emit("[SYS-WEAK-FAIL] node:${node.value}")
    fun strongFail(node: NodeId) = emit("[SYS-STRONG-FAIL] node:${node.value}")
    fun backupTakeover(deadNode: NodeId, itemIds: List<ItemId>) =
        emit("[SYS-BACKUP-TAKEOVER] node:${deadNode.value} item_ids:${itemIds.joinToString(",") { it.value }}")
    fun latencyEvict(node: NodeId, latencyMs: Int, thresholdMs: Int) =
        emit("[SYS-LATENCY-EVICT] node:${node.value} latency:${latencyMs}ms threshold:${thresholdMs}ms")
    fun marketList(itemId: ItemId, name: String, qty: Int) =
        emit("[MARKET-LIST] item_id:${itemId.value} name:\"$name\" qty:$qty")
    fun searchResult(itemId: ItemId, name: String, qty: Int, ownerId: NodeId) =
        emit("[MARKET-SEARCH-RESULT] item_id:${itemId.value} name:\"$name\" qty:$qty owner_id:${ownerId.value}")
    fun notification(publisher: NodeId, itemId: ItemId) =
        emit("[MARKET-NOTIFICATION] node:${publisher.value} posted item_id:${itemId.value}")
    fun mutexRequest(itemId: ItemId) = emit("[MUTEX-REQUEST] item_id:${itemId.value}")
    fun mutexAcquired()              = emit("[MUTEX-ACQUIRED]")
    fun mutexReleased()              = emit("[MUTEX-RELEASED]")
    fun buySuccess(itemId: ItemId, bought: Int, remaining: Int) =
        emit("[MARKET-BUY-SUCCESS] item_id:${itemId.value} qty_bought:$bought remaining_qty:$remaining")
    fun buyFailOutOfStock(itemId: ItemId) =
        emit("[MARKET-BUY-FAIL] item_id:${itemId.value} reason:OUT_OF_STOCK")

    internal fun boot(msg: String) = emit("[NODE-BOOT] $msg")

    private fun emit(s: String) = sink(s)
}
