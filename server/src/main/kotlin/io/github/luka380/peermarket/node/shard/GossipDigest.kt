package io.github.luka380.peermarket.node.shard

data class GossipDigest(val epoch: Long, val lamport: Long) {
    fun newerThan(other: GossipDigest): Boolean =
        epoch > other.epoch || (epoch == other.epoch && lamport > other.lamport)
}
