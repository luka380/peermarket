package io.github.luka380.peermarket.shared.proto

import kotlinx.serialization.json.Json
import kotlin.test.Test
import kotlin.test.assertEquals

class WitnessFramesJsonTest {

    private val j = Json { encodeDefaults = true }

    @Test fun `witness request round trip`() {
        val b = WitnessRequestBody(suspectNodeId = "nodeA")
        val back = j.decodeFromString(WitnessRequestBody.serializer(), j.encodeToString(WitnessRequestBody.serializer(), b))
        assertEquals(b, back)
    }

    @Test fun `witness reply round trip both branches`() {
        val ok = WitnessReplyBody("nodeA", ok = true, staleMs = 5_000)
        val no = WitnessReplyBody("nodeA", ok = false, staleMs = -1)
        assertEquals(ok, j.decodeFromString(WitnessReplyBody.serializer(), j.encodeToString(WitnessReplyBody.serializer(), ok)))
        assertEquals(no, j.decodeFromString(WitnessReplyBody.serializer(), j.encodeToString(WitnessReplyBody.serializer(), no)))
    }
}
