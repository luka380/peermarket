package io.github.luka380.peermarket.shared.model

import kotlinx.serialization.Serializable
import io.github.luka380.peermarket.shared.id.ItemId
import io.github.luka380.peermarket.shared.id.NodeId

@Serializable
data class Item(
    val id: ItemId,
    val name: String,
    val qty: Int,
    val ownerId: NodeId,
    val epoch: Long,
    val lamport: Long,
)
