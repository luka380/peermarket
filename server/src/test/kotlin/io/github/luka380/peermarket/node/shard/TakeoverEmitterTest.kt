package io.github.luka380.peermarket.node.shard

import io.github.luka380.peermarket.node.log.MarketLogger
import io.github.luka380.peermarket.shared.id.ItemId
import io.github.luka380.peermarket.shared.id.NodeId
import io.github.luka380.peermarket.shared.shard.SHARD_COUNT
import io.github.luka380.peermarket.shared.shard.ShardIndex
import io.github.luka380.peermarket.shared.shard.shardOf
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class TakeoverEmitterTest {

    private val captured = mutableListOf<String>()
    @BeforeTest fun install() { MarketLogger.sink = { captured.add(it) } }
    @AfterTest  fun restore() { MarketLogger.sink = ::println; captured.clear() }

    private fun memWithPrimary(p: NodeId): ShardMembership {
        val map = (0 until SHARD_COUNT).associate { ShardIndex(it) to listOf(p) }
        return ShardMembership(epoch = 1, lamport = 0, map = map)
    }

    @Test fun `emits BACKUP-TAKEOVER for inherited items`() {
        val selfId = NodeId("survivor")
        val deadId = NodeId("dead")
        val store = ItemStore()
        store.upsert(StoredItem(ItemId("i1"), "a", 1, deadId, 1, 1))
        store.upsert(StoredItem(ItemId("i2"), "b", 1, deadId, 1, 2))
        store.upsert(StoredItem(ItemId("i3"), "c", 1, NodeId("other"), 1, 3))   // not inherited

        val prev = memWithPrimary(deadId)
        val next = memWithPrimary(selfId)

        TakeoverEmitter(selfId, store).emit(prev, next, deadId)

        val line = captured.single { it.startsWith("[SYS-BACKUP-TAKEOVER]") }
        assertTrue(line.contains("node:dead"), line)
        assertTrue(line.contains("i1"), line)
        assertTrue(line.contains("i2"), line)
        assertTrue(!line.contains("i3"), line)
    }

    @Test fun `no emission when no items inherited`() {
        val selfId = NodeId("survivor")
        val deadId = NodeId("dead")
        val store = ItemStore()
        store.upsert(StoredItem(ItemId("i1"), "a", 1, NodeId("other"), 1, 1))

        val prev = memWithPrimary(deadId)
        val next = memWithPrimary(selfId)

        TakeoverEmitter(selfId, store).emit(prev, next, deadId)
        assertEquals(0, captured.size)
    }
}
