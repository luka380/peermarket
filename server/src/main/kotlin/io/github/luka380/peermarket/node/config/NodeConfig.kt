package io.github.luka380.peermarket.node.config

data class NodeConfig(
    val nodeId: String?,                    // null → generated UUIDv7
    val listenPort: Int,
    val controlPort: Int,
    /** When set, the GUI-routable host published in HELLO/WELCOME/snapshot — kept separate
     *  from the peer-routable host (which is always the auto-detected one) so Docker port
     *  mapping doesn't break inter-container P2P traffic. */
    val advertiseControlHost: String?,
    /** When set, the control port published to peers + GUI instead of [controlPort]. */
    val advertiseControlPort: Int?,
    val bootstrap: Bootstrap,
    val weakFailMs: Long,
    val strongFailMs: Long,
    val shardReplicas: Int,
    val shardCount: Int,
    val maxNeighbors: Int?,                 // null → auto
    val mdns: Mdns,
    val latency: Latency,
    val clusterSecret: String?,
    /** Default mirrors the DISCOVERY_PROVIDERS codeDefault in ConfigLoader. */
    val discovery: Discovery = Discovery(setOf("mdns", "bootstrap"), emptyList()),
) {
    data class Bootstrap(val host: String, val port: Int)
    data class Mdns(val enabled: Boolean, val timeoutMs: Long)
    data class Discovery(val providers: Set<String>, val staticPeers: List<String>)
    data class Latency(
        val simulateEnabled: Boolean,
        val baseMsMin: Int,
        val baseMsMax: Int,
        val jitterMs: Int,
        val linkSoftMs: Int,
        val linkHardMs: Int,
    )

    companion object { val EMPTY_SECRET: String? = null }
}
