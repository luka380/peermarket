package org.example.peermarket.shared.proto

import kotlinx.serialization.json.Json
import kotlin.test.Test
import kotlin.test.assertEquals

class FramesJsonTest {

    private val j = Json { encodeDefaults = true }

    @Test fun `hello body round trip`() {
        val h = HelloBody(nodeId = "node-a", listenPort = 7001, ringKey = 12345UL)
        val s = j.encodeToString(HelloBody.serializer(), h)
        val back = j.decodeFromString(HelloBody.serializer(), s)
        assertEquals(h, back)
    }

    @Test fun `welcome body with peers round trip`() {
        val w = WelcomeBody(
            nodeId = "node-b",
            ringKey = 999UL,
            knownPeers = listOf(
                KnownPeer("node-c", "127.0.0.1", 7002, 5UL),
                KnownPeer("node-d", "127.0.0.1", 7003, 8UL),
            ),
        )
        val back = j.decodeFromString(WelcomeBody.serializer(), j.encodeToString(WelcomeBody.serializer(), w))
        assertEquals(w, back)
    }
}
