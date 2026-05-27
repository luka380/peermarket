package org.example.peermarket.shared.shard

import org.example.peermarket.shared.id.ItemId

expect fun shardOf(itemId: ItemId): ShardIndex
