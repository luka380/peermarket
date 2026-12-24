package io.github.luka380.peermarket.node.config

import kotlin.io.path.createTempFile
import kotlin.io.path.deleteExisting
import kotlin.io.path.writeText
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull

class NodeConfigTest {
    private val minimal = mapOf("LISTEN_PORT" to "7001", "BOOTSTRAP_HOST" to "10.0.0.9", "BOOTSTRAP_PORT" to "7000")

    private fun problem(vararg changes: Pair<String, String>): String =
        assertFailsWith<ConfigError> { NodeConfig.parse(minimal + changes) }.message.orEmpty()

    @Test
    fun `without further settings a node is reachable only from its own machine`() {
        val config = NodeConfig.parse(minimal)
        assertEquals("127.0.0.1", config.listenHost)
        assertEquals("127.0.0.1", config.controlHost)
        assertEquals("127.0.0.1", config.advertisedHost)
        assertEquals(Address("10.0.0.9", 7000), config.bootstrap)
        assertEquals(setOf(DiscoveryMethod.BOOTSTRAP), config.discovery)
        assertEquals(4_000, config.settings.weakFailMs)
        assertEquals(10_000, config.settings.strongFailMs)
        assertNull(config.clusterKey)
    }

    @Test
    fun `required settings must be there`() {
        assertEquals("LISTEN_PORT is missing", assertFailsWith<ConfigError> { NodeConfig.parse(emptyMap()) }.message)
        assertEquals("LISTEN_PORT is missing", problem("LISTEN_PORT" to " "))
        assertEquals("BOOTSTRAP_HOST is missing", problem("BOOTSTRAP_HOST" to ""))
        assertEquals("STATIC_PEERS is missing", problem("DISCOVERY" to "static"))
        assertNull(NodeConfig.parse(mapOf("LISTEN_PORT" to "7001", "START_NETWORK" to "true")).bootstrap)
    }

    @Test
    fun `wrong values are named`() {
        assertEquals("LISTEN_PORT must be a number from 1 to 65535", problem("LISTEN_PORT" to "70000"))
        assertEquals("LISTEN_PORT must be a number from 1 to 65535", problem("LISTEN_PORT" to "seven"))
        assertEquals("REPLICAS must be a number from 1 to 7", problem("REPLICAS" to "0"))
        assertEquals("START_NETWORK must be true or false", problem("START_NETWORK" to "yes"))
        assertEquals("DISCOVERY can contain bootstrap, static and mdns, but not dns", problem("DISCOVERY" to "dns"))
        assertEquals("DISCOVERY names no method: bootstrap, static or mdns", problem("DISCOVERY" to ","))
        assertEquals("LISTEN_HOST: there is no host named no.invalid", problem("LISTEN_HOST" to "no.invalid"))
        assertEquals("CONTROL_HOST: there is no host named no.invalid", problem("CONTROL_HOST" to "no.invalid"))
        assertEquals("CLUSTER_KEY needs at least 16 characters", problem("CLUSTER_KEY" to "short"))
        assertEquals("failure.strongMs must be larger than failure.weakMs", problem("STRONG_FAIL_MS" to "4000"))
        assertEquals(
            "STATIC_PEERS contains 10.0.0.1, which is not host:port",
            problem("DISCOVERY" to "static", "STATIC_PEERS" to "10.0.0.1"),
        )
        assertEquals(
            "NODE_NAME can have 40 letters, digits, dots, dashes and underscores",
            problem("NODE_NAME" to "my node"),
        )
    }

    @Test
    fun `the environment replaces what the file says`() {
        val file = createTempFile("node", ".env")
        try {
            file.writeText("# comment\n\nLISTEN_PORT=7001\nNODE_NAME=\"from-file\"\nSTART_NETWORK=true\n")
            assertEquals("from-file", NodeConfig.load(file, emptyMap()).name)
            val changed = NodeConfig.load(file, mapOf("NODE_NAME" to "other", "PATH" to "/bin"))
            assertEquals("other", changed.name)
            assertEquals(7001, changed.listenPort)

            file.writeText("LISTEN_PROT=7001")
            assertEquals(
                "unknown setting LISTEN_PROT in $file",
                assertFailsWith<ConfigError> {
                    NodeConfig.load(file, emptyMap())
                }.message,
            )
            file.writeText("# comment\nLISTEN_PORT 7001")
            assertEquals(
                "line 2 is not of the form KEY=value",
                assertFailsWith<ConfigError> {
                    NodeConfig.load(file, emptyMap())
                }.message,
            )
        } finally {
            file.deleteExisting()
        }
        assertFailsWith<ConfigError> { NodeConfig.load(file, minimal) }
    }

    @Test
    fun `a setting that does not fit changes nothing`() {
        val settings = Settings()
        settings.set("failure.weakMs", "3000")
        assertEquals(3_000, settings.weakFailMs)
        val before = settings.all()
        for ((key, value) in listOf(
            "failure.weakMs" to "20000",
            "failure.weakMs" to "10",
            "failure.strongMs" to "soon",
            "latency.minMs" to "-1",
            "latency.maxMs" to "9999999",
            "latency.simulate" to "maybe",
            "colour" to "red",
        )) {
            assertFailsWith<ConfigError>("$key=$value") { settings.set(key, value) }
            assertEquals(before, settings.all())
        }
    }
}
