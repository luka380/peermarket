package io.github.luka380.peermarket.node.shard

import io.github.luka380.peermarket.shared.id.NodeId

/**
 * Pure: given a current [snapshot] of shard membership and the set of nodes
 * currently believed to be alive (excluding the dead), refill any shard whose
 * replica count fell below [targetReplicas]. The candidate added is the
 * lexicographically smallest live node not yet in the replica set. Bumps
 * epoch by 1 and sets lamport to [lamportNow] iff any shard was changed.
 */
object Recruiter {

    fun refill(
        snapshot: ShardMembership,
        knownNodes: List<NodeId>,
        targetReplicas: Int,
        lamportNow: Long,
    ): ShardMembership {
        val sortedKnown = knownNodes.sortedBy { it.value }
        var next = snapshot
        var changed = false
        for ((shard, members) in snapshot.map) {
            if (members.size >= targetReplicas) continue
            val candidate = sortedKnown.firstOrNull { it !in members } ?: continue
            next = next.withMembers(shard, members + candidate)
            changed = true
        }
        return if (changed) next.copy(epoch = next.epoch + 1, lamport = lamportNow) else snapshot
    }
}
