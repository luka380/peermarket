package io.github.luka380.peermarket.node.sim

import kotlinx.coroutines.delay
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class FailureTest {
    private fun SimCluster.holders(item: String) =
        running.filter { node -> node.node.status().listings.any { it.item == item } }

    @Test
    fun `a dead seller is noticed in two phases and its listings live on`() =
        simulate(seed = 4) {
            val nodes = start(8)
            settle()
            nodes[2].run("list_item bike bike 5")
            nodes[2].run("list_item boat boat 1")
            val died = now
            nodes[2].kill(silent = true)
            settle(20_000)
            val weak = lines.filter { it.text == "[SYS-WEAK-FAIL] node:${nodes[2].id}" }
            val strong = lines.filter { it.text == "[SYS-STRONG-FAIL] node:${nodes[2].id}" }
            assertTrue(weak.isNotEmpty() && weak.all { it.time - died >= 2_900 }, "$weak")
            assertTrue(strong.isNotEmpty() && strong.all { it.time - died >= 8_900 }, "$strong")
            assertTrue(strong.all { s -> weak.any { it.node == s.node && it.time < s.time } })
            val takenOver =
                lines.filter { it.text.startsWith("[SYS-BACKUP-TAKEOVER] node:${nodes[2].id} item_ids:") }
                    .flatMap { it.text.substringAfterLast(':').split(',') }
            assertEquals(listOf("bike", "boat"), takenOver.sorted())
            for (item in listOf("bike", "boat")) {
                assertTrue(running.any { it.id == read(item)!!.owner.id })
                assertEquals(5, holders(item).size, "copies are restored")
            }
        }

    @Test
    fun `any two nodes may die at once, again and again`() =
        simulate(seed = 6) {
            start(12)
            settle()
            repeat(10) { running[it].run("list_item item-$it item-$it 5") }
            repeat(3) { wave ->
                val target = "item-${random.nextInt(10)}"
                // The two nodes that matter most to one listing.
                holders(target).filter { it.id != read(target)!!.owner.id }.take(2).forEach { it.kill() }
                settle(45_000)
                for (i in 0 until 10) {
                    assertEquals(5, read("item-$i")?.remaining, "item-$i after wave $wave")
                    assertEquals(5, holders("item-$i").size)
                }
            }
            running.last().run("buy item-3 5")
            assertEquals(1, count("[MARKET-BUY-SUCCESS] item_id:item-3 qty_bought:5 remaining_qty:0"))
        }

    @Test
    fun `a slow node is suspected at most, and never thrown out`() =
        simulate(seed = 7) {
            val nodes = start(8)
            settle()
            repeat(5) {
                nodes[3].host.frozen = true
                delay(7_000)
                nodes[3].host.frozen = false
                delay(5_000)
            }
            assertTrue(count("[SYS-WEAK-FAIL] node:${nodes[3].id}") > 0)
            assertEquals(0, count("[SYS-STRONG-FAIL]"))
        }

    @Test
    fun `a node that comes back does not bring old data back`() =
        simulate(seed = 8) {
            val nodes = start(8)
            settle()
            nodes[0].run("list_item bike bike 5")
            val sleeper = holders("bike").first { it !== nodes[0] }
            sleeper.host.frozen = true
            settle(30_000)
            assertTrue(count("[SYS-STRONG-FAIL] node:${sleeper.id}") > 0)
            nodes.first { it !== sleeper && it !== nodes[0] }.run("buy bike 3")
            sleeper.host.frozen = false
            settle(1_000)
            assertEquals(2, read("bike", by = sleeper)?.remaining)
            settle(40_000)
            assertEquals(2, read("bike", by = sleeper)?.remaining)
            assertEquals(setOf(2), running.flatMap { it.node.status().listings }.map { it.remaining }.toSet())
            assertEquals(running.size, sleeper.node.locate(0UL)!!.nodes.size, "it is part of the ring again")
        }

    @Test
    fun `without another node to confirm it, nobody is given up`() =
        simulate {
            val nodes = start(2)
            settle()
            nodes[0].run("list_item bike bike 5")
            nodes[1].kill()
            settle(60_000)
            assertEquals(1, count("[SYS-WEAK-FAIL]"))
            assertEquals(0, count("[SYS-STRONG-FAIL]"))
            nodes[0].run("buy bike 1")
            // One of two copies is not a majority, so selling could mean selling twice.
            assertTrue(nodes[0].lines.last().startsWith("[MUTEX-ABANDONED] item_id:bike reason:NO_MAJORITY"))
        }

    @Test
    fun `in a split network only the majority sells, and afterwards both parts agree`() =
        simulate(seed = 9) {
            val nodes = start(9)
            settle()
            nodes[0].run("list_item bike bike 10")
            val holders = holders("bike")
            val others = nodes - holders.toSet()
            val minority = holders.take(2) + others.take(1)
            val majority = nodes - minority.toSet()
            split(minority, majority)
            settle(5_000)
            minority.last().type("buy bike 1")
            majority.last().run("buy bike 4")
            settle(60_000)
            assertEquals(1, majority.sumOf { node -> node.lines.count { it.startsWith("[MARKET-BUY-SUCCESS]") } })
            assertEquals(0, minority.sumOf { node -> node.lines.count { it.startsWith("[MARKET-BUY-SUCCESS]") } })
            heal()
            settle(90_000)
            assertEquals(6, read("bike", by = minority.first())?.remaining)
            assertEquals(5, holders("bike").size)
            for (node in nodes) assertEquals(nodes.size, node.node.locate(0UL)!!.nodes.size, "one ring again")
            minority.last().run("buy bike 6")
            assertEquals(0, read("bike")?.remaining)
        }

    @Test
    fun `a move of a shard that was interrupted is not completed much later with nodes that are dead by then`() {
        for (step in 1..8) {
            simulate(seed = step.toLong()) {
                val nodes = start(6)
                settle(20_000)
                repeat(5) { nodes[0].run("list_item item-$it item-$it 5") }
                // The newcomer dies, and whoever proposes to move a shard to it is cut off just then, so only some hear it.
                var newcomer: SimCluster.SimNode? = null
                var sent = 0
                network.onSend = { host, text ->
                    if (""""type":"GROUP_ACCEPT"""" in text && ++sent == step) {
                        val proposer = this.nodes.first { it.host === host }
                        newcomer = this.nodes.last().also { if (it !== proposer) it.kill(silent = true) }
                        split(listOf(proposer), this.nodes - proposer)
                    }
                }
                join()
                settle(6_000)
                heal()
                settle(90_000)
                val dead = newcomer!!.id.value
                var revived = 0
                network.onSend = { _, text ->
                    if (""""type":"GROUP_ACCEPT"""" in text && dead in text) revived++
                }
                // More moves, during which two more nodes die.
                joinTogether(2)
                delay(step * 100L)
                running.shuffled(random).take(2).forEach { it.kill(silent = true) }
                settle(60_000)
                val result = running.first().node.search.find("item")
                assertEquals(0, revived, "step $step: a proposal with a dead node")
                assertEquals(emptySet(), result.missingShards, "step $step")
                assertEquals(5, result.listings.size, "step $step")
            }
        }
    }

    @Test
    fun `nodes can come and go at the same time`() =
        simulate(seed = 10) {
            val nodes = List(8) { create() }.also { enterTogether(it) }
            settle()
            repeat(8) { nodes[it].run("list_item item-$it item-$it 5") }
            repeat(4) {
                create().enter()
                running.first { node -> !node.leaving }.leave()
                running.last { it.node.joined }.type("buy item-$it 1")
                delay(1_500)
            }
            settle(60_000)
            assertEquals(8, running.size)
            repeat(8) { assertEquals(if (it < 4) 4 else 5, read("item-$it")?.remaining) }
            assertFalse(lines.any { it.text.startsWith("[SYS-STRONG-FAIL]") }, "nobody has died")
        }

    @Test
    fun `messages avoid a slow link if there is another way`() =
        simulate(seed = 12) {
            val nodes = start(16)
            settle(30_000)
            val sender = nodes[0].node
            assertTrue(sender.status().neighbours.all { it.roundTripMs != null }, "round trips are measured")
            sender.settings.set("latency.minMs", "0")
            sender.settings.set("latency.maxMs", "0")
            sender.settings.set("latency.jitterMs", "0")
            sender.settings.set("latency.simulate", "true")
            // Behind this neighbour are many positions, and most of them can be reached through others too.
            val slow = sender.status().neighbours.map { it.peer.id }.first { it != sender.status().successor }
            sender.setSimulatedDelay(slow, 900)

            suspend fun slowAnswers(): Int {
                settle(5_000)
                return (0 until 64).count { i ->
                    val before = now
                    sender.locate(i.toULong() shl 58)
                    now - before > 900
                }
            }
            val avoiding = slowAnswers()
            sender.settings.set("routing.slowLinkMs", "10000")
            val direct = slowAnswers()
            assertTrue(
                direct > 0 && avoiding < direct,
                "$avoiding slow answers when avoiding the link, $direct otherwise",
            )
        }

    @Test
    fun `a link that only one side still believes in is replaced`() =
        simulate(seed = 13) {
            val nodes = start(16)
            settle()
            // Only the node two places before wants this link. It hears of the other one by other ways too, because they
            // have shards in common, and so has no reason to suspect it.
            val ring = nodes.sortedBy { it.node.self.key }
            for ((i, node) in ring.withIndex()) network.breakConnection(node.host, ring[(i + 14) % 16].host)
            settle(15_000)
            for (node in nodes) {
                for (neighbour in node.node.status().neighbours.map { it.peer.id }) {
                    val back = nodes.first { it.id == neighbour }.node.status().neighbours
                    assertTrue(back.any { it.peer.id == node.id }, "$neighbour knows of the link to ${node.id}")
                }
            }
            assertEquals(0, count("[SYS-STRONG-FAIL]"))
        }
}
