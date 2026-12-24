package io.github.luka380.peermarket.node.discovery

import io.github.luka380.peermarket.node.MarketNode
import io.github.luka380.peermarket.node.config.DiscoveryMethod
import io.github.luka380.peermarket.node.config.NodeConfig
import kotlinx.coroutines.delay

/** Brings a node into the network, and keeps trying until that has worked. */
class Entrance(
    private val config: NodeConfig,
    private val node: MarketNode,
    private val bootstrap: BootstrapClient?,
    private val local: LocalDiscovery?,
    private val newNetworkId: () -> String,
) {
    private val self = Contact(node.self.host, node.self.port)
    private val failed = LinkedHashSet<Contact>()
    private var complained = false

    suspend fun enter() {
        if (config.startNetwork) {
            node.found(newNetworkId())
        } else {
            while (!node.joined) {
                val known = config.staticPeers.map { Contact(it.host, it.port) } + local?.find().orEmpty()
                known.filter { it != self }.any { node.join(it.host, it.port) } || askBootstrap()
                if (!node.joined) complain()
            }
        }
        local?.advertise(node.self.id.value, node.self.port)
        if (bootstrap?.register(self) ==
            false
        ) {
            node.log.node("the bootstrap server did not hear that this node has joined")
        }
    }

    private suspend fun askBootstrap(): Boolean {
        when (val reply = bootstrap?.join(failed)) {
            is Referral -> {
                val contact = reply.contact
                if (contact != self && node.join(contact.host, contact.port)) return true
                failed += contact
                if (failed.size > MAX_FAILED) failed -= failed.first()
            }

            StartNetwork -> {
                node.found(newNetworkId())
                return true
            }

            Wait, null -> Unit
        }
        return false
    }

    private suspend fun complain() {
        if (!complained) {
            node.log.node("no network found yet with ${config.discovery.joinToString { it.describe() }}, still trying")
        }
        complained = true
        delay(PAUSE_MS)
    }

    private fun DiscoveryMethod.describe() = name.lowercase()

    private companion object {
        const val PAUSE_MS = 1_000L
        const val MAX_FAILED = 20
    }
}
