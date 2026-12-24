package io.github.luka380.peermarket.ui.cluster

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class EntranceTest {
    @Test
    fun `addresses are checked before anything is opened`() {
        assertEquals(Entrance.Gateway("127.0.0.1", 7700), Entrance.parse(" 127.0.0.1:7700 ", gateway = true))
        assertEquals(Entrance.Node("host", 1), Entrance.parse("host:1", gateway = false))
        for (text in listOf("", "host", ":1", "host:0", "host:70000", "host:x", "http://host:1", "a b:1")) {
            assertNull(Entrance.parse(text, gateway = true), text)
        }
    }
}
