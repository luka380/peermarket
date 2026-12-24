package io.github.luka380.peermarket.node.market

import kotlinx.coroutines.delay
import io.github.luka380.peermarket.node.log.MarketLogger
import io.github.luka380.peermarket.shared.id.ItemId
import io.github.luka380.peermarket.shared.id.NodeId
import io.github.luka380.peermarket.shared.proto.SearchResultBody
import io.github.luka380.peermarket.shared.proto.SearchResultItem
import java.util.concurrent.ConcurrentHashMap

/**
 * Collects SEARCH_RESULT envelopes sharing a single msgId, deduplicates
 * by itemId (newer (epoch, lamport) wins), and emits one
 * [MARKET-SEARCH-RESULT] line per surviving item.
 */
class SearchGather(private val flushMs: Long = 1_500L) {

    private val inflight = ConcurrentHashMap<String, MutableMap<String, SearchResultItem>>()

    fun open(msgId: String) {
        inflight[msgId] = ConcurrentHashMap()
    }

    fun add(msgId: String, body: SearchResultBody) {
        val map = inflight[msgId] ?: return
        for (m in body.matches) {
            val cur = map[m.itemId]
            if (cur == null
                || m.epoch > cur.epoch
                || (m.epoch == cur.epoch && m.lamport > cur.lamport)
            ) {
                map[m.itemId] = m
            }
        }
    }

    /** Suspends [flushMs] then drains and emits the standardized tags. */
    suspend fun flush(msgId: String): List<SearchResultItem> {
        delay(flushMs)
        val results = inflight.remove(msgId).orEmpty().values.toList()
        results.forEach {
            MarketLogger.searchResult(
                itemId = ItemId(it.itemId),
                name = it.name,
                qty = it.qty,
                ownerId = NodeId(it.ownerId),
            )
        }
        return results
    }

    /** Synchronous drain without flushMs delay — useful in tests. */
    internal fun drainNow(msgId: String): List<SearchResultItem> =
        inflight.remove(msgId).orEmpty().values.toList()
}
