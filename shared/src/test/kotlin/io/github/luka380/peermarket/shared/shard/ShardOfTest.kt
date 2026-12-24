package io.github.luka380.peermarket.shared.shard

import io.github.luka380.peermarket.shared.id.ItemId
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class ShardOfTest {

    @Test fun `shardOf is deterministic`() {
        val id = ItemId("the-fast-phone")
        assertEquals(shardOf(id), shardOf(id))
    }

    @Test fun `shardOf returns in-range index`() {
        repeat(10_000) { i ->
            val s = shardOf(ItemId("item-$i"))
            assertTrue(s.value in 0 until SHARD_COUNT, "out of range: ${s.value}")
        }
    }

    @Test fun `shardOf distributes inputs across all 64 shards`() {
        val hit = BooleanArray(SHARD_COUNT)
        for (i in 0 until 50_000) hit[shardOf(ItemId("item-$i")).value] = true
        assertTrue(hit.all { it }, "some shards never hit; xxhash distribution suspect")
    }
}
