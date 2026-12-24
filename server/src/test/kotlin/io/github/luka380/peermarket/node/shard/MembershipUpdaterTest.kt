package io.github.luka380.peermarket.node.shard

import io.github.luka380.peermarket.shared.id.NodeId
import io.github.luka380.peermarket.shared.shard.SHARD_COUNT
import io.github.luka380.peermarket.shared.shard.ShardIndex
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class MembershipUpdaterTest {

    private fun mem(map: Map<ShardIndex, List<NodeId>>): ShardMembership =
        ShardMembership(epoch = 1, lamport = 0, map = map)

    @Test fun `dead node removed from every shard`() {
        val a = NodeId("a"); val b = NodeId("b"); val c = NodeId("c")
        val before = mem(mapOf(ShardIndex(0) to listOf(a, b, c), ShardIndex(1) to listOf(b, c, a)))
        val after = MembershipUpdater.withoutNode(before, b, lamportNow = 42)
        assertEquals(listOf(a, c), after.replicasOf(ShardIndex(0)))
        assertEquals(listOf(a, c), after.replicasOf(ShardIndex(1)))
    }

    @Test fun `primary is lowest nodeId after removal`() {
        val a = NodeId("a"); val b = NodeId("b"); val c = NodeId("c")
        val before = mem(mapOf(ShardIndex(0) to listOf(b, a, c)))  // b was primary
        val after = MembershipUpdater.withoutNode(before, b, lamportNow = 42)
        assertEquals(a, after.primaryOf(ShardIndex(0)))
    }

    @Test fun `epoch increments by one`() {
        val before = ShardMembership(epoch = 5, lamport = 0, map = mapOf(ShardIndex(0) to listOf(NodeId("a"))))
        val after = MembershipUpdater.withoutNode(before, NodeId("x"), lamportNow = 99)
        assertEquals(6L, after.epoch)
        assertEquals(99L, after.lamport)
    }

    @Test fun `removal preserves shards that didn't contain dead node`() {
        val a = NodeId("a"); val b = NodeId("b")
        val before = mem(mapOf(ShardIndex(0) to listOf(a), ShardIndex(1) to listOf(b)))
        val after = MembershipUpdater.withoutNode(before, b, lamportNow = 0)
        assertEquals(listOf(a), after.replicasOf(ShardIndex(0)))
        assertTrue(after.replicasOf(ShardIndex(1)).isEmpty())
    }

    @Test fun `removing only member empties the shard`() {
        val before = mem(mapOf(ShardIndex(0) to listOf(NodeId("a"))))
        val after = MembershipUpdater.withoutNode(before, NodeId("a"), lamportNow = 1)
        assertFalse(after.replicasOf(ShardIndex(0)).isNotEmpty())
    }
}
