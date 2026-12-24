package io.github.luka380.peermarket.node.discovery

import io.github.luka380.peermarket.node.MarketNode
import io.github.luka380.peermarket.node.NodeRuntime
import io.github.luka380.peermarket.node.config.DiscoveryMethod
import io.github.luka380.peermarket.node.config.NodeConfig
import kotlinx.coroutines.delay

/** Brings a node into the network, and keeps trying until that has worked. */
class Entrance(
    private val config: NodeConfig,
    private val node: MarketNode,
    private val runtime: NodeRuntime,
    private val bootstrap: Bootstrap?,
    private val local: LocalDiscovery?,
    private val newNetworkId: () -> String,
) {
    private val self = Contact(node.self.host, node.self.port)
    private val failed = LinkedHashSet<Contact>()
    private var registered = false
    private val said = HashSet<String>()

    suspend fun enter() {
        if (config.startNetwork) {
            // If it was running before and is started again, the network may still be there.
            if (!joinKnown()) node.found(newNetworkId())
        }
        while (!node.joined) {
            if (!joinKnown() && !askBootstrap()) delay(PAUSE_MS)
        }
        local?.advertise(node.self.id.value, node.self.port)
        if (bootstrap != null) {
            register(bootstrap)
            runtime.repeat({ REGISTER_MS }) { register(bootstrap) }
        }
    }

    /** Newcomers should no longer be sent here. */
    suspend fun leave() {
        if (registered) bootstrap?.ask(Unregister(self))
    }

    private suspend fun joinKnown(): Boolean {
        val known = config.staticPeers.map { Contact(it.host, it.port) } + local?.find().orEmpty()
        return known.filter { it != self }.any { node.join(it.host, it.port) }
    }

    private suspend fun askBootstrap(): Boolean {
        when (val reply = bootstrap?.ask(Join(self, failed.toList()))) {
            is Referral -> {
                val contact = reply.contact
                if (contact != self && node.join(contact.host, contact.port)) return true
                failed -= contact
                failed += contact
                if (failed.size > MAX_FAILED) failed -= failed.first()
                sayWaiting()
            }

            StartNetwork -> {
                node.found(newNetworkId())
                return true
            }

            is Unreachable -> {
                // Perhaps this node can reach one again, or could all the time and only the server cannot.
                failed.clear()
                say(
                    "the bootstrap server knows ${reply.known} nodes, but none of them can be reached. Waiting, " +
                        "because they may only be cut off",
                )
            }

            else -> sayWaiting()
        }
        return false
    }

    /**
     * Every node registers itself once, when it has joined. Later the network itself names one member per minute, no
     * matter how many nodes it has. So a bootstrap server that was cut off or has lost its memory still finds it.
     */
    private suspend fun register(bootstrap: Bootstrap) {
        val member = if (registered) node.memberToRecommend() ?: return else node.self
        when (bootstrap.ask(Register(Contact(member.host, member.port), node.networkId ?: return))) {
            Registered -> registered = true
            OtherNetwork -> say("the bootstrap server sends newcomers to another network, so there are two now")
            else -> if (!registered) say("the bootstrap server has not heard yet that this node has joined")
        }
    }

    private fun sayWaiting() =
        say("no network found yet with ${config.discovery.joinToString { it.describe() }}, still trying")

    private fun say(text: String) {
        if (said.add(text)) node.log.node(text)
    }

    private fun DiscoveryMethod.describe() = name.lowercase()

    private companion object {
        const val PAUSE_MS = 1_000L
        const val MAX_FAILED = 20
        const val REGISTER_MS = 60_000L
    }
}
