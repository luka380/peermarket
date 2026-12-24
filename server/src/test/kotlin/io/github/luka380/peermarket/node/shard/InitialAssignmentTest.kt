package io.github.luka380.peermarket.node.shard

import io.github.luka380.peermarket.shared.id.NodeId
import io.github.luka380.peermarket.shared.shard.SHARD_COUNT
import io.github.luka380.peermarket.shared.shard.ShardIndex
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class InitialAssignmentTest {

    @Test fun `with one node and R=3 the node owns every shard alone`() {
        val nodes = listOf(NodeId("solo"))
        val m = InitialAssignment.compute(nodes = nodes, replicas = 3)
        assertEquals(SHARD_COUNT, m.map.size)
        for (i in 0 until SHARD_COUNT) {
            assertEquals(listOf(NodeId("solo")), m.replicasOf(ShardIndex(i)))
        }
    }

    @Test fun `with three nodes and R=3 every shard has 3 distinct replicas`() {
        val nodes = listOf("a", "b", "c").map { NodeId(it) }
        val m = InitialAssignment.compute(nodes = nodes, replicas = 3)
        assertEquals(SHARD_COUNT, m.map.size)
        for (i in 0 until SHARD_COUNT) {
            val rs = m.replicasOf(ShardIndex(i))
            assertEquals(3, rs.size)
            assertEquals(3, rs.toSet().size)
        }
    }

    @Test fun `with five nodes and R=3 each node owns roughly equal share of primaries`() {
        val nodes = (0 until 5).map { NodeId("n-$it") }
        val m = InitialAssignment.compute(nodes = nodes, replicas = 3)
        val primaryCounts = HashMap<NodeId, Int>()
        for (i in 0 until SHARD_COUNT) {
            val p = m.primaryOf(ShardIndex(i))!!
            primaryCounts[p] = (primaryCounts[p] ?: 0) + 1
        }
        assertTrue(primaryCounts.values.all { it in 5..20 }, "unbalanced primaries: $primaryCounts")
    }

    @Test fun `assignment is deterministic`() {
        val nodes = (0 until 4).map { NodeId("n-$it") }
        val a = InitialAssignment.compute(nodes, replicas = 3)
        val b = InitialAssignment.compute(nodes.shuffled(), replicas = 3)
        assertEquals(a.map, b.map)
    }
}
