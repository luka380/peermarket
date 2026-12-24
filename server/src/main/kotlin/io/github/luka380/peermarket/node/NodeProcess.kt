package io.github.luka380.peermarket.node

import io.github.luka380.peermarket.node.cli.CommandRunner
import io.github.luka380.peermarket.node.config.DiscoveryMethod
import io.github.luka380.peermarket.node.config.NodeConfig
import io.github.luka380.peermarket.node.control.ControlServer
import io.github.luka380.peermarket.node.discovery.BootstrapClient
import io.github.luka380.peermarket.node.discovery.Entrance
import io.github.luka380.peermarket.node.discovery.LocalDiscovery
import io.github.luka380.peermarket.node.transport.PeerServer
import io.github.luka380.peermarket.node.transport.WebSocketNetwork
import io.github.luka380.peermarket.shared.NodeId
import io.github.luka380.peermarket.shared.Peer
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import java.io.Closeable
import java.security.SecureRandom
import kotlin.random.asKotlinRandom

/** A node with everything around it that a real one has: threads, sockets and a way into the network. */
class NodeProcess(
    private val config: NodeConfig,
    onStop: () -> Unit,
    onCrash: () -> Unit,
    private val onMistake: (Throwable) -> Unit,
) : Closeable {
    private val random = SecureRandom()
    private val scope =
        CoroutineScope(
            Dispatchers.Default.limitedParallelism(1) + SupervisorJob() +
                CoroutineExceptionHandler { _, e -> onMistake(e) },
        )
    private val runtime = NodeRuntime(scope, random.asKotlinRandom(), { System.nanoTime() / 1_000_000 }, onMistake)
    private val network = WebSocketNetwork()
    private val self =
        Peer(
            // Without the random part, a restarted node would be taken for the one that has lost its memory.
            NodeId("${config.name}-${randomHex(4)}"),
            config.advertisedHost,
            config.listenPort,
            if (config.controlHost == "0.0.0.0") config.advertisedHost else config.controlHost,
            config.controlPort,
        )
    val node = MarketNode(self, config.settings, runtime, network, config.replicas, config.clusterKey)
    private val runner =
        CommandRunner(node, runtime) {
            runtime.launch {
                entrance.leave()
                onStop()
            }
        }
    private val peers = PeerServer(config.listenHost, config.listenPort, node::accept)
    private val control =
        if (config.controlPort == 0) {
            null
        } else {
            ControlServer(config.controlHost, config.controlPort, node, runtime, runner, onCrash)
        }
    private val local =
        if (DiscoveryMethod.MDNS in config.discovery) LocalDiscovery(config.advertisedHost) else null

    private val entrance =
        Entrance(config, node, runtime, config.bootstrap?.let(::BootstrapClient), local) { randomHex(8) }

    /** Opens the ports, joins the network and then runs [commands]. */
    fun start(commands: List<String> = emptyList()) {
        peers.start()
        control?.start()
        node.log.node("id:${self.id} listens on ${config.listenHost}:${config.listenPort}")
        if (config.clusterKey == null && config.listenHost != "127.0.0.1") {
            node.log.node("no CLUSTER_KEY is set, so every program that reaches this port can join")
        }
        runner.start()
        runtime.launch {
            entrance.enter()
            commands.forEach { runner.run(it) }
        }
    }

    /** Runs a command that somebody has typed, after all earlier ones. */
    fun type(line: String) = runtime.launch { runner.run(line, patient = true) }

    /** Ends everything at once, without telling the other nodes. */
    override fun close() {
        scope.cancel()
        control?.close()
        peers.close()
        network.close()
        local?.close()
    }

    private fun randomHex(bytes: Int): String = ByteArray(bytes).also(random::nextBytes).toHexString()
}
