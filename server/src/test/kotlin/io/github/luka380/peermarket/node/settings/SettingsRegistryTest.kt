package io.github.luka380.peermarket.node.settings

import io.github.luka380.peermarket.node.config.ConfigLoader
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class SettingsRegistryTest {

    private fun cfg() = ConfigLoader.fromMap(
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
            "DISCOVERY_PROVIDERS" to "mdns,bootstrap",
        )
    )

    @Test
    fun seeds_from_config() {
        val r = SettingsRegistry(cfg())
        assertEquals(4000L, r.weakFailMs())
        assertEquals(750, r.linkHardMs())
        assertEquals(20..80, r.baseRange())
        assertEquals(setOf("mdns", "bootstrap"), r.providers())
        assertTrue(r.mdnsEnabled())
    }

    @Test
    fun set_updates_live_value_and_fires_listener() {
        val r = SettingsRegistry(cfg())
        var fired: Map<String, String>? = null
        r.onChange { fired = it }
        assertTrue(r.set("failure.weakFailMs", "1234").isSuccess)
        assertEquals(1234L, r.weakFailMs())
        assertEquals("1234", fired?.get("failure.weakFailMs"))
    }

    @Test
    fun set_parses_discovery_csv() {
        val r = SettingsRegistry(cfg())
        assertTrue(r.set("discovery.providers", "static, mdns").isSuccess)
        assertEquals(setOf("static", "mdns"), r.providers())
        assertTrue(r.set("discovery.staticPeers", "127.0.0.1:7200,127.0.0.1:7300").isSuccess)
        assertEquals(listOf("127.0.0.1:7200", "127.0.0.1:7300"), r.staticPeers())
    }

    @Test
    fun set_rejects_unknown_and_structural_keys() {
        val r = SettingsRegistry(cfg())
        assertFalse(r.set("listenPort", "9999").isSuccess)
        assertFalse(r.set("nonsense.key", "1").isSuccess)
        assertFalse(r.set("failure.weakFailMs", "not-a-number").isSuccess)
    }

    @Test
    fun snapshot_round_trips_keys() {
        val r = SettingsRegistry(cfg())
        val snap = r.snapshot()
        assertEquals("750", snap["latency.linkHardMs"])
        assertEquals("4000", snap["failure.weakFailMs"])
        assertEquals(setOf("mdns", "bootstrap"), snap["discovery.providers"]!!.split(",").toSet())
    }
}
