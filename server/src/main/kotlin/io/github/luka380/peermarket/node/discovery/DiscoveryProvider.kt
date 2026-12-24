package io.github.luka380.peermarket.node.discovery

/** What a provider advertises about this node. */
data class SelfContact(
    val nodeId: String,
    val peerHost: String,
    val listenPort: Int,
    val controlHost: String,
    val controlPort: Int,
)

/**
 * One pluggable way to find peers. Implementations are unioned by
 * [DiscoveryService]; each consults the live settings through its [isEnabled]
 * supplier so providers can be toggled at runtime.
 */
interface DiscoveryProvider {
    val name: String
    fun isEnabled(): Boolean
    fun discover(selfNodeId: String): List<BootstrapContact>
    fun advertise(self: SelfContact) {}
    fun close() {}
}
