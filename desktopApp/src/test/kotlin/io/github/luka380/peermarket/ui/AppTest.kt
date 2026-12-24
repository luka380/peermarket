package io.github.luka380.peermarket.ui

import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.graphics.asSkiaBitmap
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import io.github.luka380.peermarket.harness.Gateway
import io.github.luka380.peermarket.node.NodeProcess
import io.github.luka380.peermarket.node.config.NodeConfig
import io.github.luka380.peermarket.shared.Shards
import io.github.luka380.peermarket.shared.control.ControlAddress
import io.github.luka380.peermarket.shared.control.ControlClient
import io.github.luka380.peermarket.shared.protocol.NodeStatus
import kotlinx.coroutines.runBlocking
import org.jetbrains.skia.EncodedImageFormat
import org.jetbrains.skia.Image
import java.net.InetAddress
import java.net.ServerSocket
import java.nio.file.Path
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.io.path.createDirectories
import kotlin.io.path.writeBytes
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Uses the whole app as a person would, connected to real nodes. It is drawn into memory, not on a screen. */
@OptIn(ExperimentalTestApi::class)
class AppTest {
    private val running = ArrayList<AutoCloseable>()
    private val mistakes = CopyOnWriteArrayList<Throwable>()
    private val nodes = ArrayList<TestNode>()

    private inner class TestNode(name: String, first: TestNode?) {
        val port = freePort()
        val control = freePort()

        @Volatile
        var ended = ""
        val process: NodeProcess =
            NodeProcess(
                NodeConfig.parse(
                    mapOf(
                        "NODE_NAME" to name,
                        "LISTEN_PORT" to "$port",
                        "CONTROL_PORT" to "$control",
                        "WEAK_FAIL_MS" to "1500",
                        "STRONG_FAIL_MS" to "4000",
                    ) +
                        if (first ==
                            null
                        ) {
                            mapOf("START_NETWORK" to "true")
                        } else {
                            mapOf(
                                "DISCOVERY" to "static",
                                "STATIC_PEERS" to "127.0.0.1:${first.port}",
                            )
                        },
                ),
                onStop = { end("stopped") },
                onCrash = { end("crashed") },
                onMistake = mistakes::add,
            )
        val id: String get() = process.node.self.id.value

        /** Asked over the network, because the state of a node belongs to its own thread. */
        fun status(): NodeStatus? =
            runBlocking { ControlClient().use { it.status(ControlAddress("127.0.0.1", control)) } }

        private fun end(how: String) {
            ended = how
            Thread { process.close() }.start()
        }
    }

    private fun freePort(): Int = ServerSocket(0, 1, InetAddress.getLoopbackAddress()).use { it.localPort }

    private fun startCluster(count: Int): Int {
        repeat(count) { i ->
            val node = TestNode("node-${i + 1}", nodes.firstOrNull())
            nodes += node
            running += node.process
            node.process.start()
        }
        val port = freePort()
        running += Gateway(nodes.map { ControlAddress("127.0.0.1", it.control) }, "127.0.0.1", port).also { it.start() }
        return port
    }

    /** Waits until every shard has all its copies. Before that, a node cannot be replaced by others. */
    private fun ComposeUiTest.waitForCopies() =
        waitUntil(timeoutMillis = LIMIT_MS) {
            nodes.sumOf { it.status()?.shards ?: 0 } == Shards.COUNT * minOf(5, nodes.size)
        }

    @AfterTest
    fun close() {
        running.forEach { it.close() }
        assertEquals(emptyList(), mistakes)
    }

    private fun withApp(body: ComposeUiTest.() -> Unit) =
        AppSession().use { session ->
            runDesktopComposeUiTest(width = 1440, height = 900) {
                setContent {
                    val state by session.store.state.collectAsState()
                    AppRoot(state, session.notices, session.store::dispatch)
                }
                body()
            }
        }

    private fun ComposeUiTest.waitFor(text: String) =
        waitUntil("\"$text\" appears", LIMIT_MS) {
            onAllNodesWithText(text, substring = true).fetchSemanticsNodes().isNotEmpty()
        }

    private fun ComposeUiTest.isShown(description: String) =
        onAllNodesWithContentDescription(description).fetchSemanticsNodes().isNotEmpty()

    private fun ComposeUiTest.field(label: String): SemanticsNodeInteraction = onNode(
        hasSetTextAction() and hasText(label),
    )

    private fun ComposeUiTest.click(text: String) = onNodeWithText(text).performClick()

    private fun ComposeUiTest.connect(address: String) {
        field("Address").performTextReplacement(address)
        click("Connect")
    }

    private fun ComposeUiTest.screenshot(name: String) {
        val folder = Path.of(System.getProperty("screenshots") ?: return)
        waitForIdle()
        val image = Image.makeFromBitmap(onNode(isRoot()).captureToImage().asSkiaBitmap())
        folder.createDirectories().resolve("$name.png").writeBytes(image.encodeToData(EncodedImageFormat.PNG)!!.bytes)
    }

    @Test
    fun `everything a person can do works through the gateway`() {
        val port = startCluster(7)
        withApp {
            connect("127.0.0.1:$port")
            waitFor("7 nodes at 127.0.0.1:$port")
            onNodeWithContentDescription("Node ${nodes[0].id}").performClick()
            waitFor("id:${nodes[0].id} listens")

            // Offer. The button works only once everything is filled in properly.
            field("Name").performTextReplacement("Red Bike")
            field("Item id").performTextReplacement("no spaces")
            field("Quantity").performTextReplacement("5")
            onNodeWithText("Offer").assertIsNotEnabled()
            onNodeWithText("Letters, digits, . _ -").assertExists()
            field("Item id").performTextReplacement("bike")
            onNodeWithText("Offer").assertIsEnabled().performClick()
            waitFor("[MARKET-LIST] item_id:bike name:\"Red Bike\" qty:5")

            // Another node subscribes, searches and buys.
            nodes[3].process.type("search bike")
            onNodeWithContentDescription("Node ${nodes[3].id}").performClick()
            waitFor("[MARKET-SEARCH-RESULT] item_id:bike")
            // If this node holds a copy, that is shown elsewhere: "Red Bike: 5 left".
            assertTrue(
                onAllNodesWithText("5 left · ", substring = true).fetchSemanticsNodes().isEmpty(),
                "not searched here",
            )
            field("Its address").performTextReplacement("127.0.0.1:${nodes[0].port}")
            click("Subscribe")
            waitFor("[MARKET-SUBSCRIBED] node:${nodes[0].id}")
            field("Search by name").performTextReplacement("bike")
            click("Search")
            waitFor("5 left · bike · sold by ${nodes[0].id}")
            onAllNodesWithText("Buy")[0].performClick()
            waitFor("[MARKET-BUY-SUCCESS] item_id:bike qty_bought:1 remaining_qty:4")
            waitFor("4 left · bike")
            waitFor("1 result for \"bike\"")
            waitForCopies()
            click("Theme: System")
            screenshot("light")
            click("Theme: Light")
            screenshot("dark")

            nodes[0].process.type("list_item boat Boat 1")
            waitFor("[MARKET-NOTIFICATION] node:${nodes[0].id} posted item_id:boat")
            click("Unsubscribe")
            waitFor("[MARKET-UNSUBSCRIBED]")

            field("Filter").performTextReplacement("BUY-SUCC")
            waitUntil(timeoutMillis = LIMIT_MS) {
                onAllNodesWithText("[MARKET-UNSUBSCRIBED]", substring = true).fetchSemanticsNodes().isEmpty()
            }
            waitFor("[MARKET-BUY-SUCCESS]")
            click("Clear")
            waitUntil(timeoutMillis = LIMIT_MS) {
                onAllNodesWithText("[MARKET-BUY-SUCCESS]", substring = true).fetchSemanticsNodes().isEmpty()
            }
            field("Filter").performTextReplacement("")

            click("Disconnect")
            waitFor("The nodes appear here once you are connected.")
        }
    }

    @Test
    fun `settings, delays, and both ways to end a node`() {
        val port = startCluster(4)
        withApp {
            connect("127.0.0.1:$port")
            waitFor("4 nodes at")
            waitForCopies()
            val chosen = nodes[1]
            onNodeWithContentDescription("Node ${chosen.id}").performClick()
            waitFor("id:${chosen.id} listens")

            field("latency.maxMs").performScrollTo().performTextReplacement("120")
            clickNextTo("latency.maxMs")
            waitUntil(timeoutMillis = LIMIT_MS) { chosen.process.node.settings.latencyMaxMs == 120 }
            waitFor("[NODE] latency.maxMs=120")
            field("failure.weakMs").performScrollTo().performTextReplacement("90000")
            clickNextTo("failure.weakMs")
            waitFor("failure.strongMs must be larger than failure.weakMs")
            assertEquals(1_500, chosen.process.node.settings.weakFailMs)

            val neighbour = nodes[2].id
            onNodeWithContentDescription("Delay to $neighbour").performScrollTo()
                .performSemanticsAction(SemanticsActions.SetProgress) { setTo -> assertTrue(setTo(700f)) }
            waitUntil(timeoutMillis = LIMIT_MS) {
                chosen.status()?.neighbours?.find { it.peer.id.value == neighbour }?.simulatedDelayMs in 690..710
            }

            onNodeWithText("Stop node").performScrollTo().performClick()
            click("Cancel")
            onNodeWithText("Stop node").performClick()
            click("Stop")
            waitUntil(timeoutMillis = LIMIT_MS) { chosen.ended == "stopped" }
            waitFor("3 nodes at")
            waitFor("id:${nodes[0].id} listens")

            onNodeWithText("Crash node").performClick()
            click("Crash")
            waitUntil(timeoutMillis = LIMIT_MS) { nodes[0].ended == "crashed" }
            waitUntil(timeoutMillis = LIMIT_MS) { isShown("Node ${nodes[0].id}, suspected") }
            screenshot("failure")
            waitFor("2 nodes at")
            waitFor("[SYS-STRONG-FAIL] node:${nodes[0].id}")
            waitUntil(timeoutMillis = LIMIT_MS) { !isShown("Node ${nodes[0].id}, suspected") }
        }
    }

    /** The "Set" button in the row of a setting: the only one that is enabled, because only this value was edited. */
    private fun ComposeUiTest.clickNextTo(setting: String) {
        val top = field(setting).fetchSemanticsNode().boundsInRoot.top
        val buttons = onAllNodesWithText("Set")
        val index = buttons.fetchSemanticsNodes().indexOfFirst { it.boundsInRoot.center.y > top }
        buttons[index].performClick()
    }

    @Test
    fun `a single node is enough, and a wrong address is explained`() {
        startCluster(3)
        withApp {
            onNodeWithText("Connect").assertIsEnabled()
            field("Address").performTextReplacement("nowhere")
            onNodeWithText("Connect").assertIsNotEnabled()
            connect("127.0.0.1:${freePort()}")
            waitFor("No node answers at 127.0.0.1:")
            click("Single node")
            connect("127.0.0.1:${nodes[2].control}")
            waitFor("3 nodes at")

            // Nothing of the cluster is left after the end of the connection.
            click("Disconnect")
            val wrong = "127.0.0.1:${freePort()}"
            connect(wrong)
            waitFor("No node answers at $wrong")
            field("Address").assertTextContains(wrong)
            onNodeWithText("The nodes appear here once you are connected.").assertExists()
        }
    }

    private companion object {
        const val LIMIT_MS = 30_000L
    }
}
