package io.github.luka380.peermarket.node.config

import io.github.luka380.peermarket.shared.Limits
import java.net.Inet4Address
import java.net.InetAddress
import java.net.UnknownHostException
import java.nio.file.Path
import kotlin.io.path.exists
import kotlin.io.path.readText

class ConfigError(message: String) : Exception(message)

data class Address(val host: String, val port: Int) {
    override fun toString(): String = "$host:$port"

    companion object {
        /** Returns null unless [text] has the form host:port. */
        fun parse(text: String): Address? {
            val host = text.substringBeforeLast(':', "").trim()
            val port = text.substringAfterLast(':').trim().toIntOrNull() ?: return null
            return if (host.isEmpty() || host.any { it.isWhitespace() } ||
                port !in 1..65535
            ) {
                null
            } else {
                Address(host, port)
            }
        }
    }
}

enum class DiscoveryMethod { BOOTSTRAP, STATIC, MDNS }

/** What is fixed when a node starts. The rest is in [Settings]. */
class NodeConfig(
    val name: String,
    val listenHost: String,
    val listenPort: Int,
    val advertisedHost: String,
    val controlHost: String,
    val controlPort: Int,
    val startNetwork: Boolean,
    val discovery: Set<DiscoveryMethod>,
    val bootstrap: Address?,
    val staticPeers: List<Address>,
    val replicas: Int,
    val clusterKey: String?,
    val settings: Settings,
) {
    companion object {
        private val defaults =
            mapOf(
                "NODE_NAME" to "node",
                "LISTEN_HOST" to "127.0.0.1",
                "CONTROL_HOST" to "127.0.0.1",
                "CONTROL_PORT" to "7901",
                "START_NETWORK" to "false",
                "DISCOVERY" to "bootstrap",
                "REPLICAS" to "5",
                "WEAK_FAIL_MS" to "4000",
                "STRONG_FAIL_MS" to "10000",
                "SLOW_LINK_MS" to "500",
                "LATENCY_SIMULATE" to "true",
                "LATENCY_MIN_MS" to "20",
                "LATENCY_MAX_MS" to "80",
                "LATENCY_JITTER_MS" to "20",
            )
        private val withoutDefault =
            setOf("LISTEN_PORT", "ADVERTISE_HOST", "BOOTSTRAP_HOST", "BOOTSTRAP_PORT", "STATIC_PEERS", "CLUSTER_KEY")

        const val MIN_KEY_LENGTH = 16

        /** Settings from the environment replace those from [file]. */
        fun load(file: Path?, environment: Map<String, String>): NodeConfig {
            if (file != null && !file.exists()) throw ConfigError("there is no file $file")
            val fromFile = file?.let { EnvFile.parse(it.readText()) }.orEmpty()
            val known = defaults.keys + withoutDefault
            (fromFile.keys - known).firstOrNull()?.let { throw ConfigError("unknown setting $it in $file") }
            return parse(fromFile + environment.filterKeys { it in known })
        }

        fun parse(values: Map<String, String>): NodeConfig {
            val reader = Reader(defaults + values.filterValues { it.isNotBlank() })
            val discovery =
                reader.list("DISCOVERY").map { name ->
                    DiscoveryMethod.entries.find { it.name.equals(name, ignoreCase = true) }
                        ?: throw ConfigError("DISCOVERY can contain bootstrap, static and mdns, but not $name")
                }.toSet()
            if (discovery.isEmpty()) throw ConfigError("DISCOVERY names no method: bootstrap, static or mdns")
            val startNetwork = reader.boolean("START_NETWORK")
            val listenHost = reader.ownHost("LISTEN_HOST")
            return NodeConfig(
                name = reader.text("NODE_NAME").also {
                    if (!Limits.isIdentifier(it) || it.length > MAX_NAME_LENGTH) {
                        throw ConfigError(
                            "NODE_NAME can have $MAX_NAME_LENGTH letters, digits, dots, dashes and underscores",
                        )
                    }
                },
                listenHost = listenHost,
                listenPort = reader.port("LISTEN_PORT"),
                advertisedHost = reader.optional("ADVERTISE_HOST") ?: reachableHost(listenHost),
                controlHost = reader.ownHost("CONTROL_HOST"),
                controlPort = reader.number("CONTROL_PORT", 0..65535),
                startNetwork = startNetwork,
                discovery = discovery,
                bootstrap =
                    if (DiscoveryMethod.BOOTSTRAP in discovery && !startNetwork) {
                        Address(reader.text("BOOTSTRAP_HOST"), reader.port("BOOTSTRAP_PORT"))
                    } else {
                        null
                    },
                staticPeers =
                    if (DiscoveryMethod.STATIC in discovery) {
                        reader.list("STATIC_PEERS").map {
                            Address.parse(it) ?: throw ConfigError("STATIC_PEERS contains $it, which is not host:port")
                        }
                    } else {
                        emptyList()
                    },
                replicas = reader.number("REPLICAS", 1..7),
                clusterKey = reader.optional("CLUSTER_KEY")?.also {
                    if (it.length < MIN_KEY_LENGTH) {
                        throw ConfigError("CLUSTER_KEY needs at least $MIN_KEY_LENGTH characters")
                    }
                },
                settings = Settings(
                    weakFailMs = reader.number("WEAK_FAIL_MS").toLong(),
                    strongFailMs = reader.number("STRONG_FAIL_MS").toLong(),
                    slowLinkMs = reader.number("SLOW_LINK_MS").toLong(),
                    simulateLatency = reader.boolean("LATENCY_SIMULATE"),
                    latencyMinMs = reader.number("LATENCY_MIN_MS"),
                    latencyMaxMs = reader.number("LATENCY_MAX_MS"),
                    latencyJitterMs = reader.number("LATENCY_JITTER_MS"),
                ),
            )
        }

        private const val MAX_NAME_LENGTH = 40

        /** The address others can use for a node that listens on [listenHost]. */
        private fun reachableHost(listenHost: String): String {
            val address = InetAddress.getByName(listenHost)
            if (!address.isAnyLocalAddress) return listenHost
            val own = InetAddress.getLocalHost()
            if (own !is Inet4Address || own.isLoopbackAddress) {
                throw ConfigError("ADVERTISE_HOST is needed, because the address of this machine cannot be determined")
            }
            return own.hostAddress
        }
    }

    private class Reader(private val values: Map<String, String>) {
        fun optional(key: String): String? = values[key]

        fun text(key: String): String = values[key] ?: throw ConfigError("$key is missing")

        fun ownHost(key: String): String =
            text(key).also {
                try {
                    InetAddress.getByName(it)
                } catch (_: UnknownHostException) {
                    throw ConfigError("$key: there is no host named $it")
                }
            }

        fun number(key: String, range: IntRange = 0..Int.MAX_VALUE): Int =
            text(key).toIntOrNull()?.takeIf { it in range }
                ?: throw ConfigError("$key must be a number from ${range.first} to ${range.last}")

        fun port(key: String): Int = number(key, 1..65535)

        fun boolean(key: String): Boolean =
            text(key).toBooleanStrictOrNull() ?: throw ConfigError("$key must be true or false")

        fun list(key: String): List<String> = text(key).split(',').map { it.trim() }.filter { it.isNotEmpty() }
    }
}
