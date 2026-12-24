package io.github.luka380.peermarket.node.transport

import io.github.luka380.peermarket.node.config.Settings
import io.github.luka380.peermarket.shared.NodeId
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class LatencyShaperTest {
    private val a = NodeId("a")

    @Test
    fun `delays stay in the configured range and differ from message to message`() {
        val settings = Settings(simulateLatency = true, latencyMinMs = 20, latencyMaxMs = 80, latencyJitterMs = 10)
        val shaper = LatencyShaper(settings, Random(1))
        val delays = List(200) { shaper.nextDelay(a) }
        assertTrue(delays.all { it in 20..90 })
        assertTrue(delays.max() - delays.min() <= 10)
        assertTrue(delays.zipWithNext().any { (x, y) -> y < x }, "so messages can overtake each other")
        settings.set("latency.maxMs", "20")
        assertEquals(20, shaper.baseDelay(a), "a changed setting works at once")
    }

    @Test
    fun `a chosen delay replaces the drawn one until the link ends`() {
        val shaper = LatencyShaper(Settings(simulateLatency = true, latencyJitterMs = 0), Random(1))
        shaper.choose(a, 700)
        assertEquals(700, shaper.nextDelay(a))
        shaper.forget(a)
        assertTrue(shaper.nextDelay(a) <= 80)
        assertFailsWith<IllegalArgumentException> { shaper.choose(a, -1) }
        assertFailsWith<IllegalArgumentException> { shaper.choose(a, 10_001) }
    }

    @Test
    fun `nothing is delayed when it is switched off`() {
        val shaper = LatencyShaper(Settings(simulateLatency = false), Random(1))
        assertEquals(0, shaper.nextDelay(a))
        assertFailsWith<IllegalArgumentException> { shaper.choose(a, 100) }
    }
}
