package io.github.luka380.peermarket.node.discovery

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.Closeable
import java.net.InetAddress
import javax.jmdns.JmDNS
import javax.jmdns.ServiceInfo

/** Finds nodes in the same local network with multicast DNS. Nothing is sent unless this is switched on. */
class LocalDiscovery(address: String) : Closeable {
    private val jmdns = JmDNS.create(InetAddress.getByName(address))

    suspend fun find(): List<Contact> =
        withContext(Dispatchers.IO) {
            jmdns.list(SERVICE, SEARCH_MS).flatMap { service ->
                service.inet4Addresses.map { Contact(it.hostAddress, service.port) }
            }
        }

    suspend fun advertise(name: String, port: Int) =
        withContext(Dispatchers.IO) {
            jmdns.registerService(ServiceInfo.create(SERVICE, name, port, "PeerMarket node"))
        }

    override fun close() = jmdns.close()

    private companion object {
        const val SERVICE = "_peermarket._tcp.local."
        const val SEARCH_MS = 1_500L
    }
}
