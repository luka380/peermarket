package io.github.luka380.peermarket.node.shard

import io.github.luka380.peermarket.shared.id.NodeId
import io.github.luka380.peermarket.shared.shard.ShardIndex
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class RecruiterTest {

    private fun mem(map: Map<ShardIndex, List<NodeId>>): ShardMembership =
        ShardMembership(epoch = 1, lamport = 0, map = map)

    @Test fun `fully replicated stays unchanged`() {
        val before = mem(mapOf(ShardIndex(0) to listOf(NodeId("a"), NodeId("b"), NodeId("c"))))
        val after = Recruiter.refill(before, listOf(NodeId("a"), NodeId("b"), NodeId("c"), NodeId("d")), 3, lamportNow = 9)
        assertEquals(before, after)
    }

    @Test fun `under-replicated shard pulls in lowest unused node`() {
        val before = mem(mapOf(ShardIndex(0) to listOf(NodeId("b"))))
        val after = Recruiter.refill(before, listOf(NodeId("a"), NodeId("b"), NodeId("c")), 3, lamportNow = 9)
        assertEquals(listOf(NodeId("b"), NodeId("a")), after.replicasOf(ShardIndex(0)))
        assertEquals(2L, after.epoch)
        assertEquals(9L, after.lamport)
    }

    @Test fun `no candidates available is a no-op`() {
        val before = mem(mapOf(ShardIndex(0) to listOf(NodeId("a"))))
        val after = Recruiter.refill(before, listOf(NodeId("a")), 3, lamportNow = 9)
        assertEquals(before, after)
    }

    @Test fun `refills multiple shards independently`() {
        val before = mem(mapOf(
            ShardIndex(0) to listOf(NodeId("a")),
            ShardIndex(1) to listOf(NodeId("b")),
        ))
        val after = Recruiter.refill(before, listOf(NodeId("a"), NodeId("b"), NodeId("c"), NodeId("d")), 2, lamportNow = 9)
        assertTrue(after.replicasOf(ShardIndex(0)).size == 2)
        assertTrue(after.replicasOf(ShardIndex(1)).size == 2)
    }
}
