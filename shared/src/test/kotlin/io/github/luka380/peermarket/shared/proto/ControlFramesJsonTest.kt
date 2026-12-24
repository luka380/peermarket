package io.github.luka380.peermarket.shared.proto

import kotlinx.serialization.json.Json
import kotlin.test.Test
import kotlin.test.assertEquals

class ControlFramesJsonTest {
    private val j = Json { encodeDefaults = true }

    @Test fun `snapshot body round trip`() {
        val b = SnapshotBody(
            selfNodeId = "self", selfHost = "127.0.0.1", selfPort = 7001,
            neighbors = listOf(ControlPeerView("nA", "127.0.0.1", 7002, 5UL, 12, 50)),
            items = 3,
        )
        assertEquals(b, j.decodeFromString(SnapshotBody.serializer(), j.encodeToString(SnapshotBody.serializer(), b)))
    }

    @Test fun `event body round trip`() {
        val b = EventBody("[MARKET-LIST] item_id:i name:\"Phone\" qty:3")
        assertEquals(b, j.decodeFromString(EventBody.serializer(), j.encodeToString(EventBody.serializer(), b)))
    }

    @Test fun `cmd round trips`() {
        val li = CmdListItemBody("Phone", 3)
        val s = CmdSearchBody("Phone")
        val sub = CmdSubscribeBody("h", 7001)
        val buy = CmdBuyBody("i", 2)
        val lat = SetSimulatedLatencyBody("h:7001", 250)
        assertEquals(li, j.decodeFromString(CmdListItemBody.serializer(), j.encodeToString(CmdListItemBody.serializer(), li)))
        assertEquals(s, j.decodeFromString(CmdSearchBody.serializer(), j.encodeToString(CmdSearchBody.serializer(), s)))
        assertEquals(sub, j.decodeFromString(CmdSubscribeBody.serializer(), j.encodeToString(CmdSubscribeBody.serializer(), sub)))
        assertEquals(buy, j.decodeFromString(CmdBuyBody.serializer(), j.encodeToString(CmdBuyBody.serializer(), buy)))
        assertEquals(lat, j.decodeFromString(SetSimulatedLatencyBody.serializer(), j.encodeToString(SetSimulatedLatencyBody.serializer(), lat)))
    }
}
