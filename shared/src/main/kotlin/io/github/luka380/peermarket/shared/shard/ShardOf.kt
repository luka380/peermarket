package io.github.luka380.peermarket.shared.shard

import io.github.luka380.peermarket.shared.id.ItemId

expect fun shardOf(itemId: ItemId): ShardIndex
