package io.github.luka380.peermarket.node.config

import java.nio.file.Path

object ConfigLoader {

    private val codeDefaults: Map<String, String> = mapOf(
        "CONTROL_PORT"               to "7901",
        "WEAK_FAIL_MS"               to "4000",
        "STRONG_FAIL_MS"             to "10000",
        "SHARD_REPLICAS"             to "3",
        "SHARD_COUNT"                to "64",
        "MDNS_ENABLED"               to "false",
        "MDNS_TIMEOUT_MS"            to "1500",
        "LATENCY_SIMULATE_ENABLED"   to "true",
        "LATENCY_BASE_MS_MIN"        to "20",
        "LATENCY_BASE_MS_MAX"        to "80",
        "LATENCY_JITTER_MS"          to "20",
        "LATENCY_LINK_SOFT_MS"       to "250",
        "LATENCY_LINK_HARD_MS"       to "750",
        // Default: neighbors come from the bootstrap server only. mDNS is off and
        // STATIC_PEERS is empty unless explicitly configured. A node is fully
        // self-contained at boot — registers with bootstrap, takes one contact, and
        // self-organizes; with no reachable peers it starts a new network alone.
        "DISCOVERY_PROVIDERS"        to "bootstrap",
    )

    fun load(envFile: Path? = null, processEnv: Map<String, String> = emptyMap()): NodeConfig {
        val fileMap = envFile?.let { EnvFile.parseFile(it) } ?: emptyMap()
        val merged = codeDefaults + fileMap + relevant(processEnv)
        return fromMap(merged)
    }

    fun fromMap(map: Map<String, String>): NodeConfig {
        fun req(k: String): String = map[k] ?: error("missing required config key: $k")
        fun opt(k: String): String? = map[k]?.takeIf { it.isNotBlank() }
        fun optInt(k: String): Int? = opt(k)?.toInt()
        fun bool(k: String): Boolean = req(k).equals("true", ignoreCase = true)

        return NodeConfig(
            nodeId               = opt("NODE_ID"),
            listenPort           = req("LISTEN_PORT").toInt(),
            controlPort          = req("CONTROL_PORT").toInt(),
            advertiseControlHost = opt("ADVERTISE_CONTROL_HOST") ?: opt("ADVERTISE_HOST"),
            advertiseControlPort = optInt("ADVERTISE_CONTROL_PORT"),
            bootstrap            = NodeConfig.Bootstrap(
                host = req("BOOTSTRAP_HOST"),
                port = req("BOOTSTRAP_PORT").toInt(),
            ),
            weakFailMs     = req("WEAK_FAIL_MS").toLong(),
            strongFailMs   = req("STRONG_FAIL_MS").toLong(),
            shardReplicas  = req("SHARD_REPLICAS").toInt(),
            shardCount     = req("SHARD_COUNT").toInt(),
            maxNeighbors   = optInt("MAX_NEIGHBORS"),
            mdns           = NodeConfig.Mdns(
                enabled    = bool("MDNS_ENABLED"),
                timeoutMs  = req("MDNS_TIMEOUT_MS").toLong(),
            ),
            latency        = NodeConfig.Latency(
                simulateEnabled = bool("LATENCY_SIMULATE_ENABLED"),
                baseMsMin       = req("LATENCY_BASE_MS_MIN").toInt(),
                baseMsMax       = req("LATENCY_BASE_MS_MAX").toInt(),
                jitterMs        = req("LATENCY_JITTER_MS").toInt(),
                linkSoftMs      = req("LATENCY_LINK_SOFT_MS").toInt(),
                linkHardMs      = req("LATENCY_LINK_HARD_MS").toInt(),
            ),
            clusterSecret  = opt("CLUSTER_SECRET"),
            discovery      = NodeConfig.Discovery(
                providers   = csvSet(req("DISCOVERY_PROVIDERS")),
                staticPeers = csvList(map["STATIC_PEERS"]),
            ),
        )
    }

    // Provider names are case-insensitive tokens (lowercased); peer host:port
    // strings must preserve case, so only csvSet lowercases.
    private fun csvSet(s: String): Set<String> =
        s.split(",").map { it.trim().lowercase() }.filter { it.isNotEmpty() }.toSet()

    private fun csvList(s: String?): List<String> =
        s?.split(",")?.map { it.trim() }?.filter { it.isNotEmpty() } ?: emptyList()

    private fun relevant(env: Map<String, String>): Map<String, String> {
        val keys = codeDefaults.keys + setOf(
            "NODE_ID", "LISTEN_PORT", "BOOTSTRAP_HOST", "BOOTSTRAP_PORT",
            "MAX_NEIGHBORS", "CLUSTER_SECRET",
            "ADVERTISE_HOST", "ADVERTISE_CONTROL_HOST", "ADVERTISE_CONTROL_PORT",
            "DISCOVERY_PROVIDERS", "STATIC_PEERS",
        )
        return env.filterKeys { it in keys }
    }
}
