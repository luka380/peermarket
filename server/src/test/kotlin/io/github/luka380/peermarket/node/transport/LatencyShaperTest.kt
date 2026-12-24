package io.github.luka380.peermarket.node.transport

import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.time.measureTime

class LatencyShaperTest {

    @Test fun `default base latency is within configured range`() {
        val s = LatencyShaper(seed = 42L, baseRange = { 20..80 }, jitter = { 0 })
        val a = s.baseLatencyMs("peer-a")
        val b = s.baseLatencyMs("peer-b")
        assertTrue(a in 20..80, "base for peer-a out of range: $a")
        assertTrue(b in 20..80, "base for peer-b out of range: $b")
    }

    @Test fun `base latency is stable per peer`() {
        val s = LatencyShaper(seed = 7L, baseRange = { 0..1000 }, jitter = { 0 })
        assertEquals(s.baseLatencyMs("peer-x"), s.baseLatencyMs("peer-x"))
    }

    @Test fun `override replaces base`() {
        val s = LatencyShaper(seed = 1L, baseRange = { 0..0 }, jitter = { 0 })
        s.override("peer-y", 250)
        assertEquals(250, s.baseLatencyMs("peer-y"))
    }

    @Test fun `delay sleeps approximately base + jitter`() {
        val s = LatencyShaper(seed = 3L, baseRange = { 50..50 }, jitter = { 0 })
        val elapsed = measureTime { runBlocking { s.delayFor("peer-z") } }
        assertTrue(elapsed.inWholeMilliseconds in 45..200, "elapsed=$elapsed")
    }

    @Test fun `jitter can reorder small concurrent frames`() = runBlocking {
        val s = LatencyShaper(seed = 9L, baseRange = { 10..10 }, jitter = { 40 })
        val log = mutableListOf<Int>()
        val tasks = (1..50).map { i ->
            async {
                s.delayFor("peer-r")
                synchronized(log) { log.add(i) }
            }
        }
        tasks.awaitAll()
        assertEquals((1..50).toSet(), log.toSet())
        assertTrue(log.toList() != (1..50).toList())
    }

    @Test fun `delayFor returns immediately when disabled`() = runBlocking {
        val s = LatencyShaper(seed = 1L, baseRange = { 100_000..100_000 }, jitter = { 0 }, enabled = { false })
        val start = System.nanoTime()
        s.delayFor("peer-a")
        val elapsedMs = (System.nanoTime() - start) / 1_000_000
        assertTrue(elapsedMs < 1_000, "disabled shaper should not delay; took ${elapsedMs}ms")
    }
}
