package io.github.luka380.peermarket.shared.shard

import net.openhft.hashing.LongHashFunction
import io.github.luka380.peermarket.shared.id.ItemId

private val xx = LongHashFunction.xx()

actual fun shardOf(itemId: ItemId): ShardIndex {
    val h = xx.hashChars(itemId.value).toULong()
    return ShardIndex((h % SHARD_COUNT.toULong()).toInt())
}
