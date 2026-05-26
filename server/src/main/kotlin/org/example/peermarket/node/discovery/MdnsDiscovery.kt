package org.example.peermarket.node.discovery

import javax.jmdns.JmDNS
import javax.jmdns.ServiceInfo
import java.net.InetAddress

data class MdnsPeer(val nodeId: String, val host: String, val port: Int)

class MdnsDiscovery(private val serviceType: String = "_peermarket._tcp.local.") {

    private var jmdns: JmDNS? = null
    private var registered: ServiceInfo? = null

    fun start() {
        jmdns = JmDNS.create(InetAddress.getLocalHost())
    }

    fun advertise(nodeId: String, port: Int) {
        val j = requireNotNull(jmdns) { "start() first" }
        val info = ServiceInfo.create(
            serviceType,
            "peermarket-$nodeId",
            port,
            0, 0,
            mapOf("nodeId" to nodeId),
        )
        j.registerService(info)
        registered = info
    }

    fun browse(timeoutMs: Long): List<MdnsPeer> {
        val j = jmdns ?: return emptyList()
        val infos: Array<ServiceInfo> = j.list(serviceType, timeoutMs)
        return infos.mapNotNull { info ->
            val nid = info.getPropertyString("nodeId") ?: return@mapNotNull null
            val host = info.getHostAddresses().firstOrNull() ?: return@mapNotNull null
            MdnsPeer(nodeId = nid, host = host, port = info.port)
        }
    }

    fun stop() {
        registered?.let { jmdns?.unregisterService(it) }
        jmdns?.close()
        jmdns = null
        registered = null
    }
}
