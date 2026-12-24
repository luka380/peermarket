package io.github.luka380.peermarket.shared.proto

import kotlinx.serialization.json.Json
import kotlin.test.Test
import kotlin.test.assertEquals

class FramesJsonTest {

    private val j = Json { encodeDefaults = true }

    @Test fun `hello body round trip`() {
        val h = HelloBody(nodeId = "node-a", listenHost = "10.55.0.21", listenPort = 7001, ringKey = 12345UL)
        val s = j.encodeToString(HelloBody.serializer(), h)
        val back = j.decodeFromString(HelloBody.serializer(), s)
        assertEquals(h, back)
    }

    @Test fun `welcome body with peers round trip`() {
        val w = WelcomeBody(
            nodeId = "node-b",
            listenHost = "10.55.0.22",
            listenPort = 7001,
            ringKey = 999UL,
            knownPeers = listOf(
                KnownPeer("node-c", "10.55.0.23", 7001, 5UL),
                KnownPeer("node-d", "10.55.0.24", 7001, 8UL),
            ),
        )
        val back = j.decodeFromString(WelcomeBody.serializer(), j.encodeToString(WelcomeBody.serializer(), w))
        assertEquals(w, back)
    }
}
