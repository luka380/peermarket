package io.github.luka380.peermarket.node.cli

import io.github.luka380.peermarket.node.MarketNode
import io.github.luka380.peermarket.node.NodeRuntime
import io.github.luka380.peermarket.node.config.Settings
import io.github.luka380.peermarket.shared.NodeId
import io.github.luka380.peermarket.shared.Peer
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runTest
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class CommandRunnerTest {
    private val lines = ArrayList<String>()
    private var stops = 0

    private inner class Fixture(test: TestScope) {
        val runtime = NodeRuntime(test.backgroundScope, Random(1), { test.currentTime }, onError = { throw it })
        val node = MarketNode(Peer(NodeId("n"), "h", 1), Settings(), runtime, { _, _ -> null }, 5)
        val runner = CommandRunner(node, runtime) { stops++ }

        init {
            node.log.listen(lines::add)
            runner.start()
        }
    }

    @Test
    fun `however many commands are typed at once, each has its turn`() =
        runTest {
            with(Fixture(this)) {
                node.found("net")
                val results = List(1_500) { async { runner.run("list_item p$it thing 1", patient = true) } }.awaitAll()
                assertTrue(results.all { it == null })
                assertEquals(
                    List(1_500) { "[MARKET-LIST] item_id:p$it name:\"thing\" qty:1" },
                    lines.filter { "MARKET-LIST" in it },
                )
            }
        }

    @Test
    fun `whoever does not want to wait is refused when the queue is full`() =
        runTest {
            with(Fixture(this)) {
                node.found("net")
                val waiting = List(1_200) { launch { runner.run("search x") } }
                testScheduler.runCurrent()
                assertEquals(199, lines.count { it == "[ERROR] too many commands are waiting" })
                waiting.joinAll()
            }
        }

    @Test
    fun `before the node has joined, typed commands wait, and others are told why nothing happens`() =
        runTest {
            with(Fixture(this)) {
                val typed = listOf("list_item bike bike 5", "buy bike 1").map {
                    async { runner.run(it, patient = true) }
                }
                advanceTimeBy(60_000)
                assertEquals(listOf("[NODE] waiting until this node has joined a network"), lines)
                assertEquals("this node has not joined a network yet", runner.run("search bike"))
                assertNull(runner.run("get failure.weakMs"), "needs nobody else, and does not wait for the others")
                node.found("net")
                assertEquals(listOf(null, null), typed.awaitAll())
                assertTrue("[MARKET-BUY-SUCCESS] item_id:bike qty_bought:1 remaining_qty:4" in lines)
            }
        }

    @Test
    fun `a node can be stopped before it has joined`() =
        runTest {
            with(Fixture(this)) {
                launch { runner.run("search x", patient = true) }.also { advanceTimeBy(1_000) }.also { job ->
                    assertNull(runner.run("stop"))
                    assertEquals(1, stops)
                    job.cancel()
                }
            }
        }

    @Test
    fun `after stop nothing begins any more`() =
        runTest {
            with(Fixture(this)) {
                node.found("net")
                runner.run("list_item bike bike 5")
                assertNull(runner.run("stop"))
                assertEquals(1, stops)
                assertEquals(
                    "this node has stopped, so it no longer carries out: buy bike 1",
                    runner.run("buy bike 1"),
                )
                assertTrue(lines.none { "MUTEX" in it })
            }
        }

    @Test
    fun `the caller learns when its command begins`() =
        runTest {
            with(Fixture(this)) {
                node.found("net")
                val order = ArrayList<String>()
                node.log.listen(order::add)
                runner.run("search x") { order += "start" }
                assertEquals(listOf("start", "[MARKET-SEARCH-DONE] name:\"x\" results:0 missing_shards:0"), order)
            }
        }
}
