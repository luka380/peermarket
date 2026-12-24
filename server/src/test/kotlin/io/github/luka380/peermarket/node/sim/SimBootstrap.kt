package io.github.luka380.peermarket.node.sim

import io.github.luka380.peermarket.node.discovery.Bootstrap
import io.github.luka380.peermarket.node.discovery.BootstrapReply
import io.github.luka380.peermarket.node.discovery.BootstrapRequest
import io.github.luka380.peermarket.node.discovery.Contact
import io.github.luka380.peermarket.node.discovery.ContactBook
import io.github.luka380.peermarket.node.discovery.Register
import io.github.luka380.peermarket.node.discovery.SavedContacts
import io.github.luka380.peermarket.node.discovery.Sight
import kotlinx.coroutines.delay

/** The real contact book of a bootstrap server behind the simulated network, so it can be cut off like any node. */
class SimBootstrap(private val cluster: SimCluster) {
    private var saved = SavedContacts()
    private var book = open()

    val known: Set<Contact> get() = book.known

    /** How often members were named here. */
    var registrations = 0
        private set

    private fun open() = ContactBook(saved, { cluster.now }, cluster.random, { saved = it }, ::look)

    /** The process ends and starts again, with or without the file in which it has kept its contacts. */
    fun restart(withFile: Boolean) {
        if (!withFile) saved = SavedContacts()
        book = open()
    }

    fun clientFor(port: () -> Int) =
        object : Bootstrap {
            override suspend fun ask(request: BootstrapRequest): BootstrapReply? {
                if (!isConnected(port())) return null
                if (request is Register) registrations++
                val reply = book.answer(request)
                return reply.takeIf { isConnected(port()) }
            }
        }

    private suspend fun isConnected(port: Int): Boolean =
        cluster.network.areConnected(PORT, port).also { delay(if (it) 20 else 5_000) }

    private suspend fun look(contact: Contact): Sight {
        val host = cluster.network.hosts[contact.port]
        if (host == null || host.silent || host.frozen || !isConnected(contact.port)) {
            delay(1_000)
            return Sight.Unclear
        }
        val network = cluster.running.find { it.port == contact.port }?.node?.networkId
        return if (network == null) Sight.Nobody else Sight.Member(network)
    }

    companion object {
        const val PORT = 1
    }
}
