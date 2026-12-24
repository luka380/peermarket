package io.github.luka380.peermarket.node.sim

import io.github.luka380.peermarket.node.transport.Connection
import io.github.luka380.peermarket.node.transport.Network
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.random.Random

/** How badly the simulated network behaves. Delays are drawn for every message, so messages overtake each other. */
data class Weather(
    val minDelayMs: Long = 5,
    val maxDelayMs: Long = 40,
    val loss: Double = 0.0,
    val duplicates: Double = 0.0,
)

/** Connects simulated nodes. Everything random comes from one seed. */
class SimNetwork(private val scope: CoroutineScope, private val random: Random) {
    /** One end of the network: something that can be reached at a port. */
    inner class Host(
        val port: Int,
        private val accept: suspend (Connection) -> Unit,
        private val scope: CoroutineScope,
    ) :
        Network {
        /** A switched-off host does not answer. A process that has ended refuses connections right away. */
        var running = true
        var silent = false

        /** Messages wait until the host continues, as for a process that was stopped for a while. */
        var frozen = false
        internal val connections = ArrayList<End>()

        override suspend fun connect(host: String, port: Int): Connection? {
            attempts += port
            delay(latency())
            val target = hosts[port]
            if (target == null || target.silent || !reaches(this, target)) {
                delay(CONNECT_LIMIT_MS)
                return null
            }
            if (!target.running) return null
            val here = End(this)
            val there = End(target)
            here.other = there
            there.other = here
            connections += here
            target.connections += there
            target.scope.launch { target.accept(there) }
            return here
        }
    }

    internal inner class End(val host: Host) : Connection {
        lateinit var other: End
        private val inbox = Channel<String>(Channel.UNLIMITED)

        override suspend fun send(text: String) {
            watch(text)
            onSend(host, text)
            if (!host.running || !reaches(host, other.host) || random.nextDouble() < weather.loss) return
            val copies = if (random.nextDouble() < weather.duplicates) 2 else 1
            repeat(copies) {
                scope.launch {
                    delay(if (isGreeting(text)) weather.minDelayMs else latency())
                    while (host.frozen || other.host.frozen) delay(FROZEN_CHECK_MS)
                    if (reaches(host, other.host) && other.host.running) other.inbox.trySend(falsify(text))
                }
            }
        }

        override suspend fun receive(): String? = inbox.receiveCatching().getOrNull()

        private var broken = false

        fun breakOff() {
            broken = true
            close()
        }

        override fun close() {
            inbox.close()
            host.connections -= this
            if (!host.silent && !broken) {
                scope.launch {
                    delay(latency() + weather.maxDelayMs)
                    if (reaches(host, other.host)) other.inbox.close()
                }
            }
        }
    }

    val hosts = HashMap<Int, Host>()
    var weather = Weather()

    /** The ports to which somebody wanted to connect. */
    val attempts = ArrayList<Int>()

    /** Ports of the hosts in each part of a split network. Hosts in different parts cannot reach each other. */
    var parts: List<Set<Int>> = emptyList()

    /** Called for every text before it is sent, for tests that stop a node at an exact point. */
    var onSend: (Host, String) -> Unit = { _, _ -> }

    /** Called for every text too, for a judge that sees everything. */
    var watch: (String) -> Unit = {}

    /** Changes texts on their way, for a network that lies. */
    var falsify: (String) -> String = { it }

    /** The connection between two hosts ends for [host], but the [other] one does not hear of it. */
    fun breakConnection(host: Host, other: Host) =
        host.connections.filter { it.other.host === other }.forEach { it.breakOff() }

    fun stop(host: Host, silent: Boolean) {
        host.silent = silent
        host.running = false
        host.connections.toList().forEach { it.close() }
    }

    private fun reaches(a: Host, b: Host): Boolean = areConnected(a.port, b.port)

    fun areConnected(a: Int, b: Int): Boolean = parts.isEmpty() || a == b || parts.any { a in it && b in it }

    /** The handshake is made before the simulated delays of a node begin, so nothing overtakes it. */
    private fun isGreeting(text: String) = text.startsWith("""{"type":""")

    private fun latency(): Long = random.nextLong(weather.minDelayMs, weather.maxDelayMs + 1)

    private companion object {
        const val CONNECT_LIMIT_MS = 3_000L
        const val FROZEN_CHECK_MS = 50L
    }
}
