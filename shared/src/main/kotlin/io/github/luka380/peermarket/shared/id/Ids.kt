package io.github.luka380.peermarket.shared.id

import kotlinx.serialization.Serializable
import kotlin.jvm.JvmInline

@JvmInline @Serializable value class NodeId(val value: String)
@JvmInline @Serializable value class ItemId(val value: String)
@JvmInline @Serializable value class ShardId(val value: String)
@JvmInline @Serializable value class RequestId(val value: String)
@JvmInline @Serializable value class SubscriptionId(val value: String)

expect object UuidV7 {
    fun newString(): String
}

fun newNodeId():         NodeId         = NodeId(UuidV7.newString())
fun newItemId():         ItemId         = ItemId(UuidV7.newString())
fun newShardId():        ShardId        = ShardId(UuidV7.newString())
fun newRequestId():      RequestId      = RequestId(UuidV7.newString())
fun newSubscriptionId(): SubscriptionId = SubscriptionId(UuidV7.newString())
