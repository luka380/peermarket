package io.github.luka380.peermarket.node.settings

import io.github.luka380.peermarket.node.config.NodeConfig
import io.github.luka380.peermarket.node.log.MarketLogger
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference

/**
 * Single source of truth for the runtime-mutable subset of [NodeConfig].
 * Seeded at boot; mutated via [set] over stdin or the /control WebSocket.
 * All getters return live values so the components that read them (failure
 * detector, neighbor cap, latency shaper, discovery providers) observe
 * changes without a restart. Structural keys are rejected by [set].
 * Note: snapshot() reads each field atomically but is not a single-instant
 * transactional view across all fields — it's a best-effort coherent map.
 */
class SettingsRegistry(initial: NodeConfig) {

    @Volatile private var simulateEnabled = initial.latency.simulateEnabled
    private val baseMsMin = AtomicInteger(initial.latency.baseMsMin)
    private val baseMsMax = AtomicInteger(initial.latency.baseMsMax)
    private val jitter = AtomicInteger(initial.latency.jitterMs)
    private val softMs = AtomicInteger(initial.latency.linkSoftMs)
    private val hardMs = AtomicInteger(initial.latency.linkHardMs)

    private val weak = AtomicLong(initial.weakFailMs)
    private val strong = AtomicLong(initial.strongFailMs)

    private val providers = AtomicReference(initial.discovery.providers)
    private val staticPeers = AtomicReference(initial.discovery.staticPeers)
    @Volatile private var mdnsOn = initial.mdns.enabled
    // -1 encodes the null/"auto" case; AtomicInteger cannot hold null.
    private val maxNeighbors = AtomicInteger(initial.maxNeighbors ?: -1)

    private val listeners = CopyOnWriteArrayList<(Map<String, String>) -> Unit>()

    fun simulateEnabled(): Boolean = simulateEnabled
    fun baseRange(): IntRange = baseMsMin.get()..baseMsMax.get()
    fun jitterMs(): Int = jitter.get()
    fun linkSoftMs(): Int = softMs.get()
    fun linkHardMs(): Int = hardMs.get()
    fun weakFailMs(): Long = weak.get()
    fun strongFailMs(): Long = strong.get()
    fun providers(): Set<String> = providers.get()
    fun staticPeers(): List<String> = staticPeers.get()
    fun mdnsEnabled(): Boolean = mdnsOn
    /** Live neighbor cap, or null = auto (caller computes a default).
     *  A stored value <= 0 (including an explicit "0") is treated as auto. */
    fun maxNeighbors(): Int? = maxNeighbors.get().takeIf { it > 0 }

    /** Registers a change listener. Returns a handle that removes it when invoked. */
    fun onChange(listener: (Map<String, String>) -> Unit): () -> Unit {
        listeners += listener
        return { listeners -= listener }
    }

    fun snapshot(): Map<String, String> = linkedMapOf(
        "latency.simulateEnabled" to simulateEnabled.toString(),
        "latency.baseMsMin" to baseMsMin.get().toString(),
        "latency.baseMsMax" to baseMsMax.get().toString(),
        "latency.jitterMs" to jitter.get().toString(),
        "latency.linkSoftMs" to softMs.get().toString(),
        "latency.linkHardMs" to hardMs.get().toString(),
        "failure.weakFailMs" to weak.get().toString(),
        "failure.strongFailMs" to strong.get().toString(),
        "discovery.providers" to providers.get().joinToString(","),
        "discovery.staticPeers" to staticPeers.get().joinToString(","),
        "discovery.mdnsEnabled" to mdnsOn.toString(),
        "discovery.maxNeighbors" to (maxNeighbors.get().takeIf { it > 0 }?.toString() ?: "auto"),
    )

    fun set(key: String, value: String): Result<Unit> {
        val r = runCatching {
            when (key) {
                "latency.simulateEnabled" -> simulateEnabled = value.toBooleanStrict()
                "latency.baseMsMin" -> baseMsMin.set(value.toInt())
                "latency.baseMsMax" -> baseMsMax.set(value.toInt())
                "latency.jitterMs" -> jitter.set(value.toInt())
                "latency.linkSoftMs" -> softMs.set(value.toInt())
                "latency.linkHardMs" -> hardMs.set(value.toInt())
                "failure.weakFailMs" -> weak.set(value.toLong())
                "failure.strongFailMs" -> strong.set(value.toLong())
                "discovery.providers" -> providers.set(csvSet(value))
                "discovery.staticPeers" -> staticPeers.set(csvList(value))
                "discovery.mdnsEnabled" -> mdnsOn = value.toBooleanStrict()
                "discovery.maxNeighbors" ->
                    maxNeighbors.set(if (value == "auto") -1 else value.toInt())
                else -> throw IllegalArgumentException("unknown or read-only setting '$key'")
            }
        }
        if (r.isSuccess) {
            MarketLogger.boot("setting $key=$value")
            val snap = snapshot()
            listeners.forEach { runCatching { it(snap) } }
        }
        return r
    }

    private fun csvSet(s: String): Set<String> =
        s.split(",").map { it.trim().lowercase() }.filter { it.isNotEmpty() }.toSet()

    private fun csvList(s: String): List<String> =
        s.split(",").map { it.trim() }.filter { it.isNotEmpty() }
}
