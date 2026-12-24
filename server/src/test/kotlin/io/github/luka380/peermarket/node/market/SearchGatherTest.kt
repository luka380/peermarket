package io.github.luka380.peermarket.node.market

import io.github.luka380.peermarket.shared.proto.SearchResultBody
import io.github.luka380.peermarket.shared.proto.SearchResultItem
import kotlin.test.Test
import kotlin.test.assertEquals

class SearchGatherTest {

    @Test fun `dedupes by itemId keeping the freshest version`() {
        val g = SearchGather()
        val mid = "m"
        g.open(mid)
        g.add(mid, SearchResultBody(listOf(
            SearchResultItem("i", "Phone", 3, "a", epoch = 1, lamport = 10),
        )))
        g.add(mid, SearchResultBody(listOf(
            SearchResultItem("i", "Phone", 7, "a", epoch = 1, lamport = 12),  // newer lamport
        )))
        val drained = g.drainNow(mid)
        assertEquals(1, drained.size)
        assertEquals(7, drained.first().qty)
    }

    @Test fun `keeps disjoint items from different shards`() {
        val g = SearchGather()
        val mid = "m"
        g.open(mid)
        g.add(mid, SearchResultBody(listOf(SearchResultItem("i1", "X", 1, "a", 1, 1))))
        g.add(mid, SearchResultBody(listOf(SearchResultItem("i2", "X", 2, "a", 1, 1))))
        val drained = g.drainNow(mid)
        assertEquals(setOf("i1", "i2"), drained.map { it.itemId }.toSet())
    }
}
