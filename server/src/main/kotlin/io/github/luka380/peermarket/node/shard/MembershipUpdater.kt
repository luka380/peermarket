package io.github.luka380.peermarket.node.shard

import io.github.luka380.peermarket.shared.id.NodeId

/** Pure transformations on [ShardMembership] snapshots. */
object MembershipUpdater {

    /**
     * Removes [deadNode] from every shard's replica list and re-orders the
     * survivors lexicographically by NodeId (primary = lowest). Bumps the
     * snapshot's epoch by 1 and sets its lamport to [lamportNow].
     */
    fun withoutNode(snapshot: ShardMembership, deadNode: NodeId, lamportNow: Long): ShardMembership {
        val nextMap = snapshot.map.mapValues { (_, members) ->
            members.filter { it != deadNode }.sortedBy { it.value }
        }
        return ShardMembership(
            epoch = snapshot.epoch + 1,
            lamport = lamportNow,
            map = nextMap,
        )
    }
}
