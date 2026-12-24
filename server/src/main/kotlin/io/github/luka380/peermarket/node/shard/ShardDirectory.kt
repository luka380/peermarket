package io.github.luka380.peermarket.node.shard

import io.github.luka380.peermarket.shared.ItemId
import io.github.luka380.peermarket.shared.ShardGroup
import io.github.luka380.peermarket.shared.Shards

/**
 * Which nodes hold which shard, as far as this node has heard. An outdated entry does no harm: members of an old group
 * refuse to work and answer with the newer group.
 */
class ShardDirectory {
    private val groups = arrayOfNulls<ShardGroup>(Shards.COUNT)

    operator fun get(shard: Int): ShardGroup? = groups[shard]

    operator fun get(item: ItemId): ShardGroup? = groups[Shards.of(item)]

    fun all(): List<ShardGroup> = groups.filterNotNull()

    fun epochs(): List<Long> = groups.map { it?.epoch ?: 0 }

    /** The groups that are unknown to somebody who knows [epochs]. */
    fun newerThan(epochs: List<Long>): List<ShardGroup> = all().filter { it.epoch > epochs[it.shard] }

    fun learn(group: ShardGroup) {
        if (group.epoch > (groups[group.shard]?.epoch ?: 0)) {
            groups[group.shard] = group
        }
    }
}
