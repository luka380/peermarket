package io.github.luka380.peermarket.shared.proto

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement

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
    val body: JsonElement,
)

object EnvelopeJson {
    val codec: Json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
        explicitNulls = false
    }
    fun encode(e: Envelope): String = codec.encodeToString(Envelope.serializer(), e)
    fun decode(s: String): Envelope = codec.decodeFromString(Envelope.serializer(), s)
}
