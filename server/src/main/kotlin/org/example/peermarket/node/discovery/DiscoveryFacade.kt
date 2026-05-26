package org.example.peermarket.node.discovery

import org.example.peermarket.node.config.NodeConfig
import org.example.peermarket.node.log.MarketLogger

class DiscoveryFacade(
    private val cfg: NodeConfig,
    private val mdns: MdnsDiscovery,
    private val bootstrap: BootstrapClient = BootstrapClient(cfg.bootstrap.host, cfg.bootstrap.port),
) {

    /**
     * Find ONE existing peer to seed the join handshake. Returns null when
     * this node is the first member of the network.
     */
    fun findSeed(selfNodeId: String): BootstrapContact? {
        if (cfg.mdns.enabled) {
            val peers = runCatching { mdns.browse(cfg.mdns.timeoutMs) }.getOrDefault(emptyList())
                .filter { it.nodeId != selfNodeId }
            if (peers.isNotEmpty()) {
                val p = peers.random()
                MarketLogger.boot("mdns seed=${p.nodeId} @${p.host}:${p.port}")
                return BootstrapContact(p.nodeId, p.host, p.port)
            }
            MarketLogger.boot("mdns produced no peers; falling back to bootstrap")
        }
        val seed = runCatching { bootstrap.requestOneContact() }.getOrNull()
        if (seed != null) {
            MarketLogger.boot("bootstrap seed=${seed.nodeId} @${seed.host}:${seed.port}")
        } else {
            MarketLogger.boot("bootstrap empty — starting a new network")
        }
        return seed
    }

    fun registerWithBootstrap(selfNodeId: String, selfHost: String, selfPort: Int) {
        runCatching { bootstrap.register(selfNodeId, selfHost, selfPort) }
            .onFailure { MarketLogger.boot("bootstrap register failed: ${it.message}") }
    }
}
