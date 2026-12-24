package io.github.luka380.peermarket.node.shard

import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.runBlocking
import io.github.luka380.peermarket.shared.id.ItemId
import io.github.luka380.peermarket.shared.id.NodeId
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ItemStoreTest {

    @Test fun `upsert stores the latest version`() {
        val s = ItemStore()
        val first  = StoredItem(ItemId("i"), "phone", 5, NodeId("a"), epoch = 1, lamport = 10)
        val second = first.copy(qty = 3, lamport = 11)
        s.upsert(first); s.upsert(second)
        assertEquals(second, s.get(ItemId("i")))
    }

    @Test fun `older write does not overwrite newer`() {
        val s = ItemStore()
        s.upsert(StoredItem(ItemId("i"), "x", 5, NodeId("a"), epoch = 2, lamport = 10))
        s.upsert(StoredItem(ItemId("i"), "x", 7, NodeId("a"), epoch = 1, lamport = 999))
        assertEquals(5, s.get(ItemId("i"))!!.qty)
    }

    @Test fun `concurrent upserts converge to highest version`() = runBlocking {
        val s = ItemStore()
        val tasks = (1..500).map { i ->
            async {
                s.upsert(StoredItem(ItemId("i"), "x", i, NodeId("a"), epoch = 1, lamport = i.toLong()))
            }
        }
        tasks.awaitAll()
        assertEquals(500, s.get(ItemId("i"))!!.qty)
    }

    @Test fun `get returns null for unknown items`() {
        assertNull(ItemStore().get(ItemId("missing")))
    }

    @Test fun `snapshot returns all stored items`() {
        val s = ItemStore()
        s.upsert(StoredItem(ItemId("aa"), "x", 1, NodeId("a"), 1, 1))
        s.upsert(StoredItem(ItemId("bb"), "x", 1, NodeId("a"), 1, 1))
        assertEquals(2, s.snapshot().size)
        assertTrue(s.snapshot().map { it.id }.toSet() == setOf(ItemId("aa"), ItemId("bb")))
    }
}
