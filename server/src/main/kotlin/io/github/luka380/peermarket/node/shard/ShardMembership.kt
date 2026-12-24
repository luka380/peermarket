package io.github.luka380.peermarket.node.shard

import io.github.luka380.peermarket.shared.id.NodeId
import io.github.luka380.peermarket.shared.shard.ShardIndex
import io.github.luka380.peermarket.shared.shard.SHARD_COUNT

/** Immutable snapshot of shard -> ordered replica set. members[0] is the primary. */
data class ShardMembership(
    val epoch: Long,
    val lamport: Long,
    val map: Map<ShardIndex, List<NodeId>>,
) {
    init {
        require(epoch >= 0) { "epoch must be >= 0" }
        require(lamport >= 0) { "lamport must be >= 0" }
        require(map.keys.all { it.value in 0 until SHARD_COUNT })
    }

    fun primaryOf(shard: ShardIndex): NodeId? = map[shard]?.firstOrNull()
    fun replicasOf(shard: ShardIndex): List<NodeId> = map[shard].orEmpty()
    fun shardsOwnedBy(nodeId: NodeId): List<ShardIndex> =
        map.entries.filter { nodeId in it.value }.map { it.key }

    fun withMembers(shard: ShardIndex, members: List<NodeId>): ShardMembership =
        copy(map = map + (shard to members))

    companion object {
        val EMPTY = ShardMembership(epoch = 0, lamport = 0, map = emptyMap())

        /** `(epoch, lamport)` lexically greater wins. */
        fun moreRecent(a: ShardMembership, b: ShardMembership): ShardMembership =
            if (a.epoch != b.epoch) if (a.epoch > b.epoch) a else b
            else if (a.lamport >= b.lamport) a else b
    }
}
