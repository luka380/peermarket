package io.github.luka380.peermarket.node.sim

import io.github.luka380.peermarket.node.MarketNode
import io.github.luka380.peermarket.node.NodeRuntime
import io.github.luka380.peermarket.node.cli.CommandRunner
import io.github.luka380.peermarket.node.config.NodeConfig
import io.github.luka380.peermarket.node.config.Settings
import io.github.luka380.peermarket.node.discovery.Entrance
import io.github.luka380.peermarket.shared.ItemId
import io.github.luka380.peermarket.shared.Listing
import io.github.luka380.peermarket.shared.NodeId
import io.github.luka380.peermarket.shared.Peer
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runTest
import kotlin.random.Random
import kotlin.time.Duration.Companion.minutes

/** A line printed by a node, and when. */
data class Line(val time: Long, val node: NodeId, val text: String)

/**
 * Many complete nodes in one thread, with simulated time and a simulated network. The same seed always gives exactly
 * the same run, so a failure can be repeated and examined.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class SimCluster(private val test: TestScope, seed: Long, private val replicas: Int = 5) {
    val random = Random(seed)
    private val scope = CoroutineScope(test.coroutineContext + SupervisorJob(test.coroutineContext[Job]))
    val network = SimNetwork(scope, random)
    val lines = ArrayList<Line>()
    val nodes = ArrayList<SimNode>()
    val bootstrap = SimBootstrap(this)
    private var networks = 0
    private var lastPort = 7000
    private var crash: Throwable? = null

    val now: Long get() = test.currentTime
    val running: List<SimNode> get() = nodes.filter { it.host.running }

    inner class SimNode(val port: Int, name: String = "n$port") {
        private val scope =
            CoroutineScope(
                test.coroutineContext + SupervisorJob(this@SimCluster.scope.coroutineContext[Job]) +
                    CoroutineExceptionHandler { _, e -> crash = crash ?: e },
            )
        val host: SimNetwork.Host = network.Host(port, { node.accept(it) }, scope)
        val runtime = NodeRuntime(scope, Random(random.nextLong()), { now }, onError = { crash = crash ?: it })
        val settings = Settings()
        val node: MarketNode =
            MarketNode(Peer(NodeId(name), "sim", port), settings, runtime, host, replicas).also {
                it.log.listen { text -> this@SimCluster.lines.add(Line(now, it.self.id, text)) }
            }
        private val entrance =
            Entrance(config, node, runtime, bootstrap.clientFor { port }, null) { "sim-${++networks}" }
        private val runner =
            CommandRunner(node, runtime) {
                runtime.launch {
                    entrance.leave()
                    kill(silent = false)
                }
            }.also { it.start() }
        val id: NodeId get() = node.self.id
        val lines: List<String> get() = this@SimCluster.lines.filter { it.node == id }.map { it.text }

        init {
            network.hosts[port] = host
        }

        /** Finds the network by way of the bootstrap server, as a real node does. */
        fun enter(): Job = runtime.launch { entrance.enter() }

        /** The process ends without a word. If [silent], the machine is gone too, and connections just hang. */
        fun kill(silent: Boolean = random.nextBoolean()) {
            network.stop(host, silent)
            scope.cancel()
        }

        var leaving = false
            private set
        private var commands = 0
        val busy: Boolean get() = commands > 0

        /** Types a command at this node, without waiting for it. */
        fun type(command: String): Job =
            runtime.launch {
                commands++
                runner.run(command)
                commands--
            }

        fun leave() {
            leaving = true
            type("stop")
        }

        /** Types a command and waits until the node is ready for the next one, or dead. */
        suspend fun run(command: String) = type(command).join()
    }

    suspend fun start(count: Int): List<SimNode> {
        val first = if (nodes.isEmpty()) listOf(create().also { it.node.found("sim") }) else emptyList()
        return first + test.async { List(count - first.size) { join(create()) } }.await()
    }

    fun create(): SimNode = SimNode(++lastPort).also { nodes += it }

    /** Creates a node at the address of one that has ended. As in reality, it gets a new id. */
    fun again(old: SimNode): SimNode {
        val generation = nodes.count { it.port == old.port }
        return SimNode(old.port, "n${old.port}-$generation").also { nodes += it }
    }

    suspend fun restart(old: SimNode): SimNode = join(again(old))

    /** Starts nodes that find each other only through the bootstrap server. */
    suspend fun enterTogether(entering: List<SimNode>, limitMs: Long = 120_000) {
        entering.forEach { it.enter() }
        waitUntilJoined(entering, limitMs)
    }

    suspend fun waitUntilJoined(entering: List<SimNode>, limitMs: Long = 120_000) {
        val deadline = now + limitMs
        while (!entering.all { it.node.joined || !it.host.running }) {
            if (now > deadline) throw AssertionError("not joined: ${entering.filter { !it.node.joined }.map { it.id }}")
            delay(200)
        }
    }

    /** Adds a node by way of a random member. */
    suspend fun join(node: SimNode = create()): SimNode {
        while (true) {
            val contact = running.filter { it.node.joined }.random(random)
            if (test.async { node.node.join("sim", contact.port) }.await()) return node
            delay(500)
        }
    }

    suspend fun joinTogether(count: Int): List<SimNode> = List(count) { test.async { join() } }.awaitAll()

    suspend fun settle(milliseconds: Long = 15_000) {
        delay(milliseconds)
        crash?.let { throw AssertionError("a node has crashed", it) }
    }

    /** Cuts the network into [parts]. The bootstrap server is in the one with the number [bootstrapIn]. */
    fun split(vararg parts: Collection<SimNode>, bootstrapIn: Int = 0) {
        network.parts =
            parts.mapIndexed { i, part ->
                part.map { it.port }.toSet() + if (i == bootstrapIn) setOf(SimBootstrap.PORT) else emptySet()
            }
    }

    fun heal() {
        network.parts = emptyList()
    }

    /** What a search for [item] shows, once it is complete. The name of a listing has to contain its id. */
    suspend fun read(item: String, by: SimNode = running.random(random)): Listing? {
        repeat(20) {
            val result = by.node.search.find(item)
            if (result.missingShards.isEmpty()) return result.listings.find { it.id == ItemId(item) }
            delay(1_000)
        }
        throw AssertionError("no complete answer for $item")
    }

    fun count(text: String): Int = lines.count { it.text.startsWith(text) }

    fun close() = scope.cancel()
}

/** The simulated nodes bring their own addresses. Only the ways into the network matter here. */
private val config =
    NodeConfig.parse(mapOf("LISTEN_PORT" to "1", "BOOTSTRAP_HOST" to "127.0.0.1", "BOOTSTRAP_PORT" to "1"))

/** Runs [body] with a cluster in simulated time. */
fun simulate(seed: Long = 1, replicas: Int = 5, body: suspend SimCluster.() -> Unit) =
    runTest(timeout = 30.minutes) {
        val cluster = SimCluster(this, seed, replicas)
        try {
            cluster.body()
            cluster.settle(0)
        } catch (e: Throwable) {
            println("seed $seed, last lines before the failure:")
            cluster.lines.takeLast(60).forEach { println("%8d %s %s".format(it.time, it.node, it.text)) }
            throw e
        } finally {
            cluster.close()
        }
    }
