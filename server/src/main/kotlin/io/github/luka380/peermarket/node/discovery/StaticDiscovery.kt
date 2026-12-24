package io.github.luka380.peermarket.node.discovery

/** Peers hardcoded in config (`STATIC_PEERS`). Synthetic nodeId == "host:port",
 *  which Main's outbound adapter already resolves.
 *
 *  Static peers carry no control port (defaults to 0); the real control port is learned via the
 *  HELLO/WELCOME handshake once the peer joins. */
class StaticDiscovery(
    private val enabled: () -> Boolean,
    private val peers: () -> List<String>,
) : DiscoveryProvider {
    override val name = "static"
    override fun isEnabled() = enabled()
    override fun discover(selfNodeId: String): List<BootstrapContact> =
        peers().mapNotNull { parse(it) }.filter { it.nodeId != selfNodeId }

    companion object {
        fun parse(entry: String): BootstrapContact? {
            val s = entry.trim()
            if (s.isEmpty()) return null
            val idx = s.lastIndexOf(':')
            if (idx <= 0 || idx == s.length - 1) return null
            val host = s.substring(0, idx)
            val port = s.substring(idx + 1).toIntOrNull() ?: return null
            if (port !in 1..65535) return null
            return BootstrapContact(nodeId = "$host:$port", host = host, port = port)
        }
    }
}
