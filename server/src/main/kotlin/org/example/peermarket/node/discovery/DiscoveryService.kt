package org.example.peermarket.node.discovery

/** Unions every enabled [DiscoveryProvider]; dedupes by nodeId; drops self. */
class DiscoveryService(private val providers: List<DiscoveryProvider>) {

    fun advertise(self: SelfContact) {
        providers.filter { it.isEnabled() }.forEach { runCatching { it.advertise(self) } }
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
