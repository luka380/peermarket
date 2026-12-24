package io.github.luka380.peermarket.node.transport

import io.github.luka380.peermarket.node.config.Settings
import io.github.luka380.peermarket.shared.NodeId
import kotlin.random.Random

/**
 * Delays messages as a real network would, for clusters that run on one machine. Every link gets a base delay, and
 * every message a random addition, so messages also overtake each other.
 */
class LatencyShaper(private val settings: Settings, private val random: Random) {
    /** Position of a link between the shortest and the longest base delay. Follows later changes of those settings. */
    private val position = HashMap<NodeId, Double>()
    private val chosen = HashMap<NodeId, Int>()

    /** Base delay of the link to [neighbour]. */
    fun baseDelay(neighbour: NodeId): Int {
        if (!settings.simulateLatency) return 0
        chosen[neighbour]?.let { return it }
        val share = position.getOrPut(neighbour) { random.nextDouble() }
        return settings.latencyMinMs + ((settings.latencyMaxMs - settings.latencyMinMs) * share).toInt()
    }

    fun nextDelay(neighbour: NodeId): Long =
        if (settings.simulateLatency) baseDelay(neighbour) + random.nextLong(settings.latencyJitterMs + 1L) else 0

    fun choose(neighbour: NodeId, milliseconds: Int) {
        require(settings.simulateLatency) { "simulated latency is switched off" }
        require(milliseconds in 0..MAX_DELAY_MS) { "the delay must be between 0 and $MAX_DELAY_MS ms" }
        chosen[neighbour] = milliseconds
    }

    fun forget(neighbour: NodeId) {
        position -= neighbour
        chosen -= neighbour
    }

    companion object {
        const val MAX_DELAY_MS = 10_000
    }
}
