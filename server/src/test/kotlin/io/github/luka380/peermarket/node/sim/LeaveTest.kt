package io.github.luka380.peermarket.node.sim

import kotlinx.coroutines.delay
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class LeaveTest {
    @Test
    fun `a node that stops hands everything over first`() =
        simulate {
            start(6)
            settle()
            network.weather = Weather(minDelayMs = 20, maxDelayMs = 100)
            nodes[1].run("list_item bike bike 5")
            val began = now
            nodes[1].leave()
            while (nodes[1].host.running) delay(100)
            println("stopping took ${now - began} ms")
            settle(20_000)
            assertFalse(nodes[1].lines.any { "without having handed over" in it })
            assertEquals(0, count("[SYS-WEAK-FAIL]"), "nobody had to suspect it")
            assertEquals(1, count("[SYS-BACKUP-TAKEOVER] node:${nodes[1].id} item_ids:bike"))
            val listing = read("bike")!!
            assertEquals(5, listing.remaining)
            assertTrue(running.any { it.id == listing.owner.id })
        }
}
