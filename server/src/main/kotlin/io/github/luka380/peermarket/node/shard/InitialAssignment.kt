package io.github.luka380.peermarket.node.shard

import io.github.luka380.peermarket.node.topology.RingKey
import io.github.luka380.peermarket.shared.id.NodeId
import io.github.luka380.peermarket.shared.shard.SHARD_COUNT
import io.github.luka380.peermarket.shared.shard.ShardIndex

object InitialAssignment {

    /** Number of virtual ring positions per physical node for even distribution. */
    private const val VNODES_PER_NODE = 64

    /**
     * For each shard, pick the [replicas] nodes whose virtual ring keys are nearest the
     * shard's representative ring key on the 64-bit ring. Order in the resulting
     * list is by ascending forward distance — index 0 is the primary.
     */
    fun compute(nodes: List<NodeId>, replicas: Int): ShardMembership {
        require(replicas >= 1)
        if (nodes.isEmpty()) return ShardMembership.EMPTY

        val sortedNodes = nodes.sortedBy { it.value }
        val r = replicas.coerceAtMost(sortedNodes.size)

        // Build a list of (nodeId, virtualKey) pairs — each node gets VNODES_PER_NODE entries.
        val vnodes: List<Pair<NodeId, ULong>> = sortedNodes.flatMap { nodeId ->
            (0 until VNODES_PER_NODE).map { v ->
                nodeId to RingKey.of("${nodeId.value}#$v")
            }
        }

        val entries = (0 until SHARD_COUNT).associate { i ->
            val sKey = shardKey(i)
            // Sort vnodes by forward distance from shard anchor, then pick first r distinct nodes.
            val sorted = vnodes.sortedBy { (_, k) -> RingKey.forwardDistance(sKey, k) }
            val replicas = mutableListOf<NodeId>()
            val seen = mutableSetOf<NodeId>()
            for ((nodeId, _) in sorted) {
                if (nodeId !in seen) {
                    seen += nodeId
                    replicas += nodeId
                    if (replicas.size == r) break
                }
            }
            ShardIndex(i) to replicas.toList()
        }
        return ShardMembership(epoch = 1, lamport = 0, map = entries)
    }

    /** Representative ring key of a shard: even spread of 64 anchors around the ring. */
    private fun shardKey(shardIndex: Int): ULong {
        val step = (ULong.MAX_VALUE / SHARD_COUNT.toULong()) + 1UL
        return shardIndex.toULong() * step
    }
}
