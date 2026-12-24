package io.github.luka380.peermarket.node.discovery

import io.github.luka380.peermarket.node.MarketNode
import io.github.luka380.peermarket.node.NodeRuntime
import io.github.luka380.peermarket.node.config.DiscoveryMethod
import io.github.luka380.peermarket.node.config.NodeConfig
import io.github.luka380.peermarket.shared.Peer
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
            node.onRenewContact = { member -> name(bootstrap, member) }
            register(bootstrap)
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

    /** Every node registers itself once. What the server hears later is up to [MarketNode.onRenewContact]. */
    private suspend fun register(bootstrap: Bootstrap) {
        registered = name(bootstrap, node.self)
        if (registered) return
        runtime.launch {
            while (!registered) {
                delay(REGISTER_MS)
                registered = name(bootstrap, node.self)
            }
        }
    }

    /** Names a [member] to whom newcomers can be sent. Returns whether the bootstrap server has accepted it. */
    private suspend fun name(bootstrap: Bootstrap, member: Peer): Boolean {
        val reply = bootstrap.ask(Register(Contact(member.host, member.port), node.networkId ?: return false))
        when (reply) {
            Registered -> return true
            OtherNetwork -> say("the bootstrap server sends newcomers to another network, so there are two now")
            else -> if (!registered) say("the bootstrap server has not heard yet that this node has joined")
        }
        return false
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
