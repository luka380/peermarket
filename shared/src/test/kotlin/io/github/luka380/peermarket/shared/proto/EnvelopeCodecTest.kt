package io.github.luka380.peermarket.shared.proto

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlin.test.Test
import kotlin.test.assertEquals

class EnvelopeCodecTest {

    @Test fun `round trip envelope with empty body`() {
        val body: JsonObject = buildJsonObject {}
        val env = Envelope(
            type = "PING",
            msgId = "01900000-0000-7000-8000-000000000000",
            from = "node-a",
            to = "node-b",
            lamport = 7,
            epoch = 1,
            ttl = 8,
            body = body,
        )
        val s = EnvelopeJson.encode(env)
        val back = EnvelopeJson.decode(s)
        assertEquals(env, back)
    }

    @Test fun `round trip envelope with structured body`() {
        val body = buildJsonObject {
            put("nodeId", "node-a")
            put("listenPort", 7001)
        }
        val env = Envelope(
            type = "HELLO",
            msgId = "01900000-0000-7000-8000-000000000001",
            from = "node-a",
            to = "node-b",
            lamport = 1, epoch = 0, ttl = 4,
            body = body,
        )
        val back = EnvelopeJson.decode(EnvelopeJson.encode(env))
        assertEquals(env, back)
    }
}
