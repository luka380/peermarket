package io.github.luka380.peermarket.node.discovery

import io.github.luka380.peermarket.node.log.MarketLogger

/** Discovery via the standalone bootstrap registry server. */
class BootstrapDiscovery(
    private val enabled: () -> Boolean,
    private val client: BootstrapClient,
) : DiscoveryProvider {
    override val name = "bootstrap"
    override fun isEnabled() = enabled()

    override fun advertise(self: SelfContact) {
        runCatching { client.register(self.nodeId, self.peerHost, self.listenPort, self.controlPort) }
            .onFailure { MarketLogger.boot("bootstrap register failed: ${it.message}") }
    }

    override fun discover(selfNodeId: String): List<BootstrapContact> =
        runCatching { client.requestAllContacts() }.getOrDefault(emptyList())
            .filter { it.nodeId != selfNodeId }
}
