package io.github.luka380.peermarket.node.discovery

import io.github.luka380.peermarket.node.log.MarketLogger

/** Unions every enabled [DiscoveryProvider]; dedupes by nodeId; drops self. */
class DiscoveryService(private val providers: List<DiscoveryProvider>) {

    fun advertise(self: SelfContact) {
        providers.filter { it.isEnabled() }.forEach { p ->
            runCatching { p.advertise(self) }
                .onFailure { MarketLogger.boot("${p.name} advertise failed: ${it.message}") }
        }
    }

    fun discover(selfNodeId: String): List<BootstrapContact> {
        val seen = LinkedHashMap<String, BootstrapContact>()
        for (p in providers.filter { it.isEnabled() }) {
            val found = runCatching { p.discover(selfNodeId) }.getOrDefault(emptyList())
            for (c in found) {
                if (c.nodeId == selfNodeId) continue
                seen.putIfAbsent(c.nodeId, c)
            }
        }
        return seen.values.toList()
    }

    fun close() = providers.forEach { runCatching { it.close() } }
}
