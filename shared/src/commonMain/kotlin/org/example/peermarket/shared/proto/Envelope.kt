package org.example.peermarket.shared.proto

import kotlinx.serialization.Serializable

/**
 * Wire envelope shared by every node-to-node and node-to-GUI frame.
 *
 */
@Serializable
data class Envelope(
    val v: Int = 1,
    val type: String,
    val msgId: String,
    val from: String,
    val to: String,
    val lamport: Long,
    val epoch: Long,
    val ttl: Int,
    val body: kotlinx.serialization.json.JsonElement,
)
