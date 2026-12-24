package io.github.luka380.peermarket.shared.time

import java.util.concurrent.Callable
import java.util.concurrent.Executors
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class LamportClockTest {

    @Test fun `tick monotonically increments`() {
        val c = LamportClock()
        assertEquals(1L, c.tick())
        assertEquals(2L, c.tick())
        assertEquals(3L, c.tick())
    }

    @Test fun `observe takes max plus one`() {
        val c = LamportClock(initial = 5L)
        assertEquals(11L, c.observe(remote = 10L))   // max(5,10)+1
        assertEquals(12L, c.observe(remote = 3L))    // max(11,3)+1
    }

    @Test fun `concurrent ticks all distinct`() {
        val c = LamportClock()
        val pool = Executors.newFixedThreadPool(8)
        val tasks = List(1_000) { Callable { c.tick() } }
        val results = pool.invokeAll(tasks).map { it.get() }
        pool.shutdownNow()
        assertEquals(results.size, results.toSet().size, "tick() must be unique under contention")
        assertTrue(results.max() == 1_000L)
    }
}
