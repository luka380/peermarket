package io.github.luka380.peermarket.node.transport

import kotlinx.coroutines.delay
import java.util.concurrent.ConcurrentHashMap
import kotlin.random.Random

class LatencyShaper(
    private val seed: Long = System.nanoTime(),
    private val baseRange: () -> IntRange = { 20..80 },
    private val jitter: () -> Int = { 20 },
    private val enabled: () -> Boolean = { true },
) {
    private val baseByPeer = ConcurrentHashMap<String, Int>()
    private val rng = Random(seed)

    fun baseLatencyMs(peerKey: String): Int =
        baseByPeer.computeIfAbsent(peerKey) { _ ->
            val range = baseRange()
            val r = Random(seed xor peerKey.hashCode().toLong())
            r.nextInt(range.first, range.last + 1)
        }

    fun override(peerKey: String, ms: Int) { baseByPeer[peerKey] = ms }

    suspend fun delayFor(peerKey: String) {
        if (!enabled()) return
        val j = jitter()
        val ms = baseLatencyMs(peerKey).toLong() +
            (if (j > 0) rng.nextInt(0, j + 1).toLong() else 0L)
        if (ms > 0) delay(ms)
    }
}
