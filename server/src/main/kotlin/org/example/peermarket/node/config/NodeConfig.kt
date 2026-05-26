package org.example.peermarket.node.config

data class NodeConfig(
    val nodeId: String?,                    // null → generated UUIDv7
    val listenPort: Int,
    val controlPort: Int,
    val bootstrap: Bootstrap,
    val weakFailMs: Long,
    val strongFailMs: Long,
    val shardReplicas: Int,
    val shardCount: Int,
    val maxNeighbors: Int?,                 // null → auto
    val mdns: Mdns,
    val latency: Latency,
    val clusterSecret: String?,
) {
    data class Bootstrap(val host: String, val port: Int)
    data class Mdns(val enabled: Boolean, val timeoutMs: Long)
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
