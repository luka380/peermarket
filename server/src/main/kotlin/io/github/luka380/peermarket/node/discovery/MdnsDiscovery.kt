package io.github.luka380.peermarket.node.discovery

import javax.jmdns.JmDNS
import javax.jmdns.ServiceInfo
import java.net.InetAddress

data class MdnsPeer(val nodeId: String, val host: String, val port: Int, val controlPort: Int = 0)

class MdnsDiscovery(
    private val enabled: () -> Boolean = { true },
    private val timeoutMs: () -> Long = { 1500L },
    private val serviceType: String = "_peermarket._tcp.local.",
) : DiscoveryProvider {

    override val name = "mdns"
    override fun isEnabled() = enabled()

    private var jmdns: JmDNS? = null
    private var registered: ServiceInfo? = null

    /** Idempotent. Creates the JmDNS instance (joins multicast) on first call.
     *  Lazy: the interface entry points call [ensureStarted] only when mDNS is
     *  enabled, so a node with mDNS off never touches multicast at all. */
    @Synchronized
    fun start() {
        if (jmdns != null) return
        jmdns = JmDNS.create(InetAddress.getLocalHost())
    }

    private fun ensureStarted() {
        if (jmdns == null) runCatching { start() }
    }

    fun advertise(nodeId: String, port: Int, controlPort: Int = 0) {
        val j = requireNotNull(jmdns) { "start() first" }
        val info = ServiceInfo.create(
            serviceType,
            "peermarket-$nodeId",
            port,
            0, 0,
            mapOf("nodeId" to nodeId, "controlPort" to controlPort.toString()),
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
            val cp = info.getPropertyString("controlPort")?.toIntOrNull() ?: 0
            MdnsPeer(nodeId = nid, host = host, port = info.port, controlPort = cp)
        }
    }

    fun stop() {
        registered?.let { jmdns?.unregisterService(it) }
        jmdns?.close()
        jmdns = null
        registered = null
    }

    // DiscoveryProvider interface implementations. Both lazily start JmDNS on
    // first use; DiscoveryService only calls these when isEnabled() is true.
    override fun advertise(self: SelfContact) {
        ensureStarted()
        advertise(self.nodeId, self.listenPort, self.controlPort)
    }

    override fun discover(selfNodeId: String): List<BootstrapContact> {
        ensureStarted()
        return runCatching { browse(timeoutMs()) }.getOrDefault(emptyList())
            .filter { it.nodeId != selfNodeId }
            .map { BootstrapContact(it.nodeId, it.host, it.port, it.controlPort) }
    }

    override fun close() = stop()
}
