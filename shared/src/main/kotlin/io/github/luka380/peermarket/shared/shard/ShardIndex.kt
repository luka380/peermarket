package io.github.luka380.peermarket.shared.shard

import kotlinx.serialization.Serializable
import kotlin.jvm.JvmInline

@JvmInline @Serializable
value class ShardIndex(val value: Int) {
    init { require(value in 0 until SHARD_COUNT) { "shard out of range: $value" } }
}
