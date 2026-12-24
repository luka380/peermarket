package io.github.luka380.peermarket.node.shard

import io.github.luka380.peermarket.shared.id.NodeId
import io.github.luka380.peermarket.shared.shard.ShardIndex
import java.util.concurrent.Callable
import java.util.concurrent.Executors
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class ShardMembershipStoreTest {

    @Test fun `read returns the latest snapshot`() {
        val store = ShardMembershipStore()
        assertEquals(0L, store.snapshot().epoch)
        val next = store.snapshot().withMembers(ShardIndex(0), listOf(NodeId("a")))
            .copy(epoch = 1, lamport = 5)
        store.merge(next)
        assertEquals(1L, store.snapshot().epoch)
        assertEquals(listOf(NodeId("a")), store.snapshot().replicasOf(ShardIndex(0)))
    }

    @Test fun `merge keeps the more recent snapshot`() {
        val store = ShardMembershipStore()
        store.merge(ShardMembership(epoch = 2, lamport = 5, map = mapOf(ShardIndex(0) to listOf(NodeId("a")))))
        store.merge(ShardMembership(epoch = 1, lamport = 9, map = mapOf(ShardIndex(0) to listOf(NodeId("b")))))
        assertEquals(NodeId("a"), store.snapshot().primaryOf(ShardIndex(0)))
    }

    @Test fun `concurrent merges converge`() {
        val store = ShardMembershipStore()
        val pool = Executors.newFixedThreadPool(8)
        val tasks = List(500) { i ->
            Callable {
                store.merge(
                    ShardMembership(
                        epoch = i.toLong(),
                        lamport = i.toLong(),
                        map = mapOf(ShardIndex(0) to listOf(NodeId("n-$i"))),
                    )
                )
            }
        }
        pool.invokeAll(tasks).forEach { it.get() }
        pool.shutdown()
        assertEquals(499L, store.snapshot().epoch)
        assertTrue(store.snapshot().primaryOf(ShardIndex(0)) != null)
    }
}
