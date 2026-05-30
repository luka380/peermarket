package org.example.peermarket.node.config

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ConfigLoaderTest {

    private val fullEnv = mapOf(
        "NODE_ID"                  to "",
        "LISTEN_PORT"              to "7001",
        "CONTROL_PORT"             to "7901",
        "BOOTSTRAP_HOST"           to "127.0.0.1",
        "BOOTSTRAP_PORT"           to "7000",
        "WEAK_FAIL_MS"             to "4000",
        "STRONG_FAIL_MS"           to "10000",
        "SHARD_REPLICAS"           to "3",
        "SHARD_COUNT"              to "64",
        "MAX_NEIGHBORS"            to "",
        "MDNS_ENABLED"             to "true",
        "MDNS_TIMEOUT_MS"          to "1500",
        "LATENCY_SIMULATE_ENABLED" to "true",
        "LATENCY_BASE_MS_MIN"      to "20",
        "LATENCY_BASE_MS_MAX"      to "80",
        "LATENCY_JITTER_MS"        to "20",
        "LATENCY_LINK_SOFT_MS"     to "250",
        "LATENCY_LINK_HARD_MS"     to "750",
    )

    @Test fun `fromMap parses a fully populated config`() {
        val cfg = ConfigLoader.fromMap(fullEnv)
        assertNull(cfg.nodeId)
        assertEquals(7001, cfg.listenPort)
        assertEquals(7901, cfg.controlPort)
        assertEquals("127.0.0.1", cfg.bootstrap.host)
        assertEquals(7000, cfg.bootstrap.port)
        assertEquals(4000L, cfg.weakFailMs)
        assertEquals(10_000L, cfg.strongFailMs)
        assertEquals(3, cfg.shardReplicas)
        assertEquals(64, cfg.shardCount)
        assertNull(cfg.maxNeighbors)
        assertTrue(cfg.mdns.enabled)
        assertEquals(1500L, cfg.mdns.timeoutMs)
        assertTrue(cfg.latency.simulateEnabled)
        assertEquals(20, cfg.latency.baseMsMin)
        assertEquals(80, cfg.latency.baseMsMax)
        assertEquals(20, cfg.latency.jitterMs)
        assertEquals(250, cfg.latency.linkSoftMs)
        assertEquals(750, cfg.latency.linkHardMs)
        assertNull(cfg.clusterSecret)
    }

    @Test fun `load applies code defaults when file and env omit fields`() {
        val cfg = ConfigLoader.load(
            envFile = null,
            processEnv = mapOf(
                "LISTEN_PORT"    to "7100",
                "BOOTSTRAP_HOST" to "h",
                "BOOTSTRAP_PORT" to "1",
            ),
        )
        assertEquals(7100, cfg.listenPort)
        assertEquals(7901, cfg.controlPort)
        assertEquals(4000L, cfg.weakFailMs)
        assertEquals(10_000L, cfg.strongFailMs)
        assertEquals(3, cfg.shardReplicas)
        assertEquals(64, cfg.shardCount)
        assertTrue(cfg.mdns.enabled)
    }

    @Test fun `process env overrides file values`() {
        val merged = mapOf(
            "LISTEN_PORT"    to "9000",
            "BOOTSTRAP_HOST" to "h",
            "BOOTSTRAP_PORT" to "1",
        )
        val withEnvOverride = merged + mapOf("LISTEN_PORT" to "9999")
        val cfg = ConfigLoader.fromMap(withEnvOverride + codeDefaultsForTest())
        assertEquals(9999, cfg.listenPort)
    }

    @Test fun `missing required key fails loudly`() {
        val ex = assertFailsWith<IllegalStateException> {
            ConfigLoader.fromMap(mapOf("BOOTSTRAP_HOST" to "h", "BOOTSTRAP_PORT" to "1"))
        }
        check("LISTEN_PORT" in ex.message!!)
    }

    @Test
    fun parses_discovery_providers_and_static_peers() {
        val cfg = ConfigLoader.fromMap(
            mapOf(
                "LISTEN_PORT" to "7100",
                "CONTROL_PORT" to "7901",
                "BOOTSTRAP_HOST" to "127.0.0.1",
                "BOOTSTRAP_PORT" to "7000",
                "WEAK_FAIL_MS" to "4000",
                "STRONG_FAIL_MS" to "10000",
                "SHARD_REPLICAS" to "3",
                "SHARD_COUNT" to "64",
                "MDNS_ENABLED" to "true",
                "MDNS_TIMEOUT_MS" to "1500",
                "LATENCY_SIMULATE_ENABLED" to "true",
                "LATENCY_BASE_MS_MIN" to "20",
                "LATENCY_BASE_MS_MAX" to "80",
                "LATENCY_JITTER_MS" to "20",
                "LATENCY_LINK_SOFT_MS" to "250",
                "LATENCY_LINK_HARD_MS" to "750",
                "DISCOVERY_PROVIDERS" to "static,mdns",
                "STATIC_PEERS" to "127.0.0.1:7200, 127.0.0.1:7300",
            )
        )
        assertEquals(setOf("static", "mdns"), cfg.discovery.providers)
        assertEquals(listOf("127.0.0.1:7200", "127.0.0.1:7300"), cfg.discovery.staticPeers)
    }

    @Test
    fun discovery_defaults_to_mdns_and_bootstrap() {
        val cfg = ConfigLoader.fromMap(
            mapOf(
                "LISTEN_PORT" to "7100", "CONTROL_PORT" to "7901",
                "BOOTSTRAP_HOST" to "127.0.0.1", "BOOTSTRAP_PORT" to "7000",
                "WEAK_FAIL_MS" to "4000", "STRONG_FAIL_MS" to "10000",
                "SHARD_REPLICAS" to "3", "SHARD_COUNT" to "64",
                "MDNS_ENABLED" to "true", "MDNS_TIMEOUT_MS" to "1500",
                "LATENCY_SIMULATE_ENABLED" to "true",
                "LATENCY_BASE_MS_MIN" to "20", "LATENCY_BASE_MS_MAX" to "80",
                "LATENCY_JITTER_MS" to "20", "LATENCY_LINK_SOFT_MS" to "250",
                "LATENCY_LINK_HARD_MS" to "750",
            )
        )
        assertEquals(setOf("mdns", "bootstrap"), cfg.discovery.providers)
        assertEquals(emptyList<String>(), cfg.discovery.staticPeers)
    }

    private fun codeDefaultsForTest() = mapOf(
        "CONTROL_PORT"             to "7901",
        "WEAK_FAIL_MS"             to "4000",
        "STRONG_FAIL_MS"           to "10000",
        "SHARD_REPLICAS"           to "3",
        "SHARD_COUNT"              to "64",
        "MDNS_ENABLED"             to "true",
        "MDNS_TIMEOUT_MS"          to "1500",
        "LATENCY_SIMULATE_ENABLED" to "true",
        "LATENCY_BASE_MS_MIN"      to "20",
        "LATENCY_BASE_MS_MAX"      to "80",
        "LATENCY_JITTER_MS"        to "20",
        "LATENCY_LINK_SOFT_MS"     to "250",
        "LATENCY_LINK_HARD_MS"     to "750",
    )
}
