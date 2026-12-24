package io.github.luka380.peermarket.node.process

import ch.qos.logback.classic.spi.ILoggingEvent
import ch.qos.logback.core.read.ListAppender
import io.github.luka380.peermarket.node.NodeProcess
import io.github.luka380.peermarket.node.config.NodeConfig
import io.github.luka380.peermarket.node.control.ControlCommand
import io.github.luka380.peermarket.node.discovery.BootstrapServer
import io.github.luka380.peermarket.shared.Limits
import io.github.luka380.peermarket.shared.NodeId
import io.github.luka380.peermarket.shared.Peer
import io.github.luka380.peermarket.shared.control.ControlAddress
import io.github.luka380.peermarket.shared.control.ControlClient
import io.github.luka380.peermarket.shared.protocol.Hello
import io.github.luka380.peermarket.shared.protocol.Wire
import io.ktor.client.HttpClient
import io.ktor.client.engine.cio.CIO
import io.ktor.client.plugins.websocket.DefaultClientWebSocketSession
import io.ktor.client.plugins.websocket.WebSockets
import io.ktor.client.plugins.websocket.webSocketSession
import io.ktor.client.request.header
import io.ktor.http.HttpHeaders
import io.ktor.websocket.Frame
import io.ktor.websocket.readText
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import org.slf4j.Logger
import org.slf4j.LoggerFactory
import java.io.IOException
import java.net.HttpURLConnection
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.NetworkInterface
import java.net.ServerSocket
import java.net.Socket
import java.net.URI
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Nodes with real sockets, threads and clocks, on this machine only. */
class RealClusterTest {
    private val bootstrap = BootstrapServer("127.0.0.1", 0).also { it.start() }
    private val running = ArrayList<RealNode>()
    private val mistakes = CopyOnWriteArrayList<Throwable>()

    /** What the libraries complain about. Nothing that other programs do may lead to stack traces in the output. */
    private val complaints = ListAppender<ILoggingEvent>().also { it.start() }
    private val logger = LoggerFactory.getLogger(Logger.ROOT_LOGGER_NAME) as ch.qos.logback.classic.Logger

    private inner class RealNode(
        name: String,
        vararg settings: Pair<String, String>,
        val port: Int = freePort(),
    ) {
        val control = ControlAddress("127.0.0.1", freePort())
        val lines = CopyOnWriteArrayList<String>()

        @Volatile
        var stopped = false

        @Volatile
        var crashed = false
        val process =
            NodeProcess(
                NodeConfig.parse(
                    mapOf(
                        "NODE_NAME" to name,
                        "LISTEN_PORT" to "$port",
                        "CONTROL_PORT" to "${control.port}",
                        "BOOTSTRAP_HOST" to "127.0.0.1",
                        "BOOTSTRAP_PORT" to "${bootstrap.port}",
                        "WEAK_FAIL_MS" to "1500",
                        "STRONG_FAIL_MS" to "4000",
                        "CLUSTER_KEY" to KEY,
                        *settings,
                    ),
                ),
                onStop = { stopped = true },
                onCrash = { crashed = true },
                onMistake = mistakes::add,
            )
        val id: NodeId get() = process.node.self.id

        init {
            process.node.log.listen(lines::add)
            running += this
        }

        /** What Docker asks to find out whether the node is of any use. */
        fun health(): Int =
            (URI("http://127.0.0.1:${control.port}/health").toURL().openConnection() as HttpURLConnection).responseCode

        suspend fun run(command: String): Pair<Int, List<String>> {
            val printed = ArrayList<String>()
            val code = withTimeout(LIMIT_MS) { ControlCommand.run(control, command, print = printed::add) }
            return code to printed
        }
    }

    /** Always comes to an end, unlike the function `webSocket` of Ktor, see HangUpTest. */
    private suspend fun HttpClient.talk(
        port: Int,
        path: String,
        origin: String? = null,
        block: suspend DefaultClientWebSocketSession.() -> Unit,
    ) = withTimeout(LIMIT_MS) {
        val session =
            webSocketSession(host = "127.0.0.1", port = port, path = path) {
                origin?.let { header(HttpHeaders.Origin, it) }
            }
        session.block()
        session.cancel()
    }

    private fun freePort(): Int = ServerSocket(0, 1, InetAddress.getLoopbackAddress()).use { it.localPort }

    private suspend fun until(what: String, condition: suspend () -> Boolean) {
        withTimeoutOrNull(LIMIT_MS) { while (!condition()) delay(50) }
            ?: throw AssertionError(
                "not reached: $what\n" + running.joinToString("\n") {
                    "${it.id}\n${it.lines.joinToString("\n")}"
                },
            )
    }

    private suspend fun start(count: Int): List<RealNode> {
        val nodes = List(count) { RealNode("n$it") }
        nodes.forEach { it.process.start() }
        until("everybody knows everybody") {
            ControlClient().use { client ->
                nodes.all { client.status(it.control)?.neighbours?.size == count - 1 } &&
                    // Every one of the 64 shards has its copies, at most five.
                    nodes.sumOf { client.status(it.control)?.shards ?: 0 } == 64 * minOf(5, count)
            }
        }
        return nodes
    }

    @BeforeTest
    fun listen() = logger.addAppender(complaints)

    @AfterTest
    fun close() {
        running.forEach { it.process.close() }
        bootstrap.close()
        logger.detachAppender(complaints)
        assertEquals(emptyList(), mistakes)
        assertEquals(emptyList(), complaints.list.map { "$it ${it.throwableProxy?.className}" })
    }

    @Test
    fun `the whole market works over real connections, and survives the seller`() =
        runBlocking {
            val nodes = start(5)
            bootstrap.close()
            nodes[2].run("subscribe 127.0.0.1:${nodes[0].port}")
            assertEquals(
                0 to listOf("[MARKET-LIST] item_id:bike name:\"Red Bike\" qty:5"),
                nodes[0].run("list_item bike \"Red Bike\" 5"),
            )
            until("the notification") {
                "[MARKET-NOTIFICATION] node:${nodes[0].id} posted item_id:bike" in
                    nodes[2].lines
            }
            assertEquals(
                listOf(
                    "[MUTEX-REQUEST] item_id:bike",
                    "[MUTEX-ACQUIRED]",
                    "[MARKET-BUY-SUCCESS] item_id:bike qty_bought:2 remaining_qty:3",
                    "[MUTEX-RELEASED]",
                ),
                nodes[1].run("buy bike 2").second,
            )
            nodes[0].process.close()
            until("the takeover") {
                nodes.any { "[SYS-BACKUP-TAKEOVER] node:${nodes[0].id} item_ids:bike" in it.lines }
            }
            val found = nodes[3].run("search bike").second
            assertTrue(
                found.first().startsWith("[MARKET-SEARCH-RESULT] item_id:bike name:\"Red Bike\" qty:3 owner_id:n"),
            )
            assertTrue(nodes[0].id.value !in found.first())
            assertEquals(1, nodes[4].run("buy bike").first)

            assertEquals(0, nodes[1].run("stop").first)
            until("the end of a node") { nodes[1].stopped }
        }

    @Test
    fun `with real threads too, nothing is sold twice`() =
        runBlocking {
            val nodes = start(5)
            assertEquals(0, nodes[0].run("list_item bike bike 30").first)
            nodes.forEach { node ->
                node.process.node.settings.set("latency.minMs", "0")
                node.process.node.settings.set("latency.maxMs", "10")
                repeat(10) { node.process.type("buy bike 1") }
            }
            until("every buyer has its answers") {
                nodes.all { node ->
                    node.lines.count { it == "[MUTEX-RELEASED]" } ==
                        10
                }
            }
            val left = nodes.flatMap {
                it.lines
            }.filter { "BUY-SUCCESS" in it }.map { it.substringAfter("remaining_qty:").toInt() }
            assertEquals((0..29).toList(), left.sorted(), "every piece is sold once")
            assertEquals(
                20,
                nodes.sumOf { node ->
                    node.lines.count {
                        it ==
                            "[MARKET-BUY-FAIL] item_id:bike reason:OUT_OF_STOCK"
                    }
                },
            )
        }

    @Test
    fun `when all processes have ended, they can start again at the same addresses`() =
        runBlocking {
            val first = start(3)
            assertEquals(200, first[0].health())
            assertEquals(0, first[0].run("list_item bike bike 30").first)
            first.forEach { it.process.close() }
            running.clear()
            val again = first.mapIndexed { i, old -> RealNode("again$i", port = old.port) }
            again.forEach { it.process.start() }
            until("everybody has joined") { again.all { it.process.node.joined } }
            assertEquals(1, again.map { it.process.node.networkId }.toSet().size)
            assertEquals(0, again[1].run("list_item bike bike 7").first)
        }

    @Test
    fun `the node that has started a network joins it again when it is started once more`() =
        runBlocking {
            val ports = List(2) { freePort() }

            fun first() =
                RealNode(
                    "first",
                    "START_NETWORK" to "true",
                    "DISCOVERY" to "static",
                    "STATIC_PEERS" to "127.0.0.1:${ports[1]}",
                    port = ports[0],
                )
            val other =
                RealNode("other", "DISCOVERY" to "static", "STATIC_PEERS" to "127.0.0.1:${ports[0]}", port = ports[1])
            val old = first().also { it.process.start() }
            other.process.start()
            until("both have joined") { old.process.node.joined && other.process.node.joined }
            old.process.close()
            val again = first().also { it.process.start() }
            until("it is back") { again.process.node.joined }
            assertEquals(other.process.node.networkId, again.process.node.networkId)
        }

    @Test
    fun `strangers cannot join, and their messages do no harm`() =
        runBlocking {
            val nodes = start(3)
            val stranger = RealNode("stranger", "CLUSTER_KEY" to "a-completely-wrong-key")
            stranger.process.start()
            until("the refusal") { stranger.lines.any { "wrong cluster key" in it } }
            assertTrue(!stranger.process.node.joined)

            assertEquals(503, stranger.health(), "it is of no use")

            HttpClient(CIO) { install(WebSockets) }.use { client ->
                val hello = Hello(Wire.VERSION, Peer(NodeId("evil"), "127.0.0.1", 1), null, "nonce", probe = false)
                for (texts in listOf(
                    listOf("nonsense"),
                    listOf("x".repeat(100_000)),
                    listOf(Wire.encode(hello), "{\"type\":\"CONFIRM\",\"proof\":\"00\"}", "[]"),
                    // Longer than anything a node ever sends.
                    listOf("x".repeat(Limits.MAX_PEER_FRAME_BYTES.toInt() + 1)),
                )) {
                    client.talk(nodes[0].port, "/peer") {
                        for (text in texts) {
                            val _ = runCatching { outgoing.send(Frame.Text(text)) }
                        }
                        while (!incoming.receiveCatching().isClosed) continue
                    }
                }
            }
            assertEquals(0, nodes[0].run("list_item bike bike 1").first)
            assertEquals(2, nodes[0].process.node.status().neighbours.size)
        }

    @Test
    fun `the control connection is for this machine, not for web pages`() =
        runBlocking {
            val node = RealNode("n0", "START_NETWORK" to "true")
            node.process.start()
            until("it runs") { node.process.node.joined }
            // The other addresses of this machine, under which other machines would reach it.
            val others = NetworkInterface.networkInterfaces().flatMap { it.inetAddresses() }.toList()
            for (address in others.filterNot { it.isLoopbackAddress }) {
                for (port in listOf(node.control.port, node.port)) {
                    assertFailsWith<IOException>("$address") {
                        Socket().use { it.connect(InetSocketAddress(address, port), 200) }
                    }
                }
            }
            HttpClient(CIO) { install(WebSockets) }.use { client ->
                client.talk(node.control.port, "/control", origin = "https://example.com") {
                    assertNull(
                        incoming.receiveCatching().getOrNull(),
                        "no word to a web page",
                    )
                    assertEquals("not for web pages", closeReason.await()?.message)
                }
                client.talk(node.control.port, "/control") {
                    outgoing.send(Frame.Text("""{"type":"ARE_YOU_THERE"}"""))
                    while ((incoming.receive() as Frame.Text).readText() != """{"type":"ALIVE"}""") continue
                }
                client.talk(node.control.port, "/control") {
                    outgoing.send(Frame.Text("nonsense"))
                    assertEquals("not a request", closeReason.await()?.message)
                }
                client.talk(node.control.port, "/control") {
                    outgoing.send(Frame.Text("x".repeat(Limits.MAX_CONTROL_FRAME_BYTES.toInt() + 1)))
                    while (!incoming.receiveCatching().isClosed) continue
                }
                client.talk(node.control.port, "/control") {
                    val first = assertNotNull(incoming.receive() as? Frame.Text)
                    assertTrue(first.readText().startsWith("{\"type\":\"STATUS\""))
                }
            }
            // However much the node prints at once, whoever watches misses nothing.
            HttpClient(CIO) { install(WebSockets) }.use { client ->
                client.talk(node.control.port, "/control") {
                    repeat(10_000) { node.process.node.log.print("line $it") }
                    val received = ArrayList<String>()
                    while (received.size < 10_000) {
                        val text = (incoming.receive() as Frame.Text).readText()
                        if ("\"line " in text) received += text
                    }
                    assertEquals(List(10_000) { """{"type":"LINE","text":"line $it"}""" }, received)
                }
            }
            assertEquals(
                1 to listOf("[ERROR] no node answers at 127.0.0.1:1"),
                ControlAddress("127.0.0.1", 1).let { address ->
                    val lines = ArrayList<String>()
                    ControlCommand.run(address, "status", print = lines::add) to lines
                },
            )
        }

    private companion object {
        const val KEY = "a key for this test only"
        const val LIMIT_MS = 40_000L
    }
}
