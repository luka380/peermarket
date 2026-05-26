package org.example.peermarket.shared.model

import kotlinx.serialization.Serializable
import org.example.peermarket.shared.id.ItemId
import org.example.peermarket.shared.id.NodeId

@Serializable
data class Item(
    val id: ItemId,
    val name: String,
    val qty: Int,
    val ownerId: NodeId,
    val epoch: Long,
    val lamport: Long,
)
