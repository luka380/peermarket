package io.github.luka380.peermarket.node.sim

import io.github.luka380.peermarket.shared.NodeId
import kotlinx.coroutines.delay
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class PurchaseTest {
    private val partOfPurchase = Regex(""""type":"(LOCK_\w+|PREPARE|PROMISE|ACCEPT|OK)"""")

    private fun SimCluster.boughtBy(node: SimCluster.SimNode) =
        node.lines.count { it.startsWith("[MARKET-BUY-SUCCESS]") }

    private suspend fun SimCluster.checkMarket(stock: Int, buyers: Map<NodeId, List<Int>>) {
        val purchases = History.purchases(lines, buyers)
        val listing = read("bike")!!
        assertEquals(stock.toLong(), listing.remaining + listing.sold)
        assertTrue(
            SimpleMarket.explains(stock, purchases, listing.remaining),
            "$listing\n${purchases.joinToString("\n")}",
        )
        for (node in running) {
            assertTrue(purchases.none { it.buyer == node.id && it.answer == PurchaseRecord.Answer.Open }, "${node.id}")
        }
    }

    @Test
    fun `many buyers at once get exactly what is there`() =
        simulate(seed = 3) {
            val nodes = start(12)
            settle()
            nodes[0].run("list_item bike bike 5")
            network.weather = Weather(minDelayMs = 5, maxDelayMs = 400, loss = 0.1, duplicates = 0.2)
            nodes.forEach { it.type("buy bike 1") }
            settle(60_000)
            assertEquals(5, count("[MARKET-BUY-SUCCESS]"))
            assertEquals(7, count("[MARKET-BUY-FAIL] item_id:bike reason:OUT_OF_STOCK"))
            assertEquals(0, read("bike")?.remaining)
            checkMarket(5, nodes.associate { it.id to listOf(1) })
        }

    @Test
    fun `only one buyer at a time, in the order of the requests`() {
        for (seed in 1L..10L) {
            simulate(seed) {
                val nodes = start(8)
                settle()
                nodes[0].run("list_item bike bike 100")
                network.weather = Weather(minDelayMs = 5, maxDelayMs = 300, loss = 0.05, duplicates = 0.2)
                // Everybody waits while the first one is still busy, and each request reaches the next buyer in time.
                nodes.forEach {
                    it.type("buy bike 1")
                    delay(1_500)
                }
                nodes.forEach { it.type("buy bike 1") }
                settle(90_000)
                val turns = History.purchases(lines, nodes.associate { it.id to listOf(1, 1) }).sortedBy { it.acquired }
                assertEquals(16, turns.size)
                turns.zipWithNext().forEach { (a, b) ->
                    assertTrue(
                        a.released!! <= b.acquired!!,
                        "${a.buyer} and ${b.buyer} have their turn at the same time",
                    )
                }
                val first = turns.filter { turn -> turns.first { it.buyer == turn.buyer } === turn }
                assertEquals(first.sortedBy { it.requested }, first, "nobody is overtaken")
            }
        }
    }

    @Test
    fun `a buyer that dies during its turn does not stop the others`() =
        simulate(seed = 5) {
            val nodes = start(8)
            settle()
            nodes[0].run("list_item bike bike 10")
            val victim = nodes[3]
            victim.type("buy bike 1")
            while (victim.lines.none { it == "[MUTEX-ACQUIRED]" }) delay(1)
            nodes.filter { it !== victim }.forEach { it.type("buy bike 1") }
            victim.kill(silent = true)
            settle(40_000)
            assertEquals(7, running.sumOf { boughtBy(it) })
            checkMarket(10, nodes.associate { it.id to listOf(1) })
        }

    /** One node dies just before it sends its nth message that belongs to a purchase, for every n. */
    private fun dieAtEveryStep(name: String, choose: SimCluster.(List<SimCluster.SimNode>) -> SimCluster.SimNode) {
        var step = 0
        var died: Boolean
        do {
            step++
            died = false
            simulate(seed = 11) {
                val nodes = start(7)
                settle(8_000)
                nodes[0].run("list_item bike bike 5")
                val victim = choose(nodes)
                var sent = 0
                network.onSend = { host, text ->
                    val over = count("[MUTEX-RELEASED]") == BUYERS
                    if (host === victim.host && host.running && !over && partOfPurchase in text && ++sent == step) {
                        died = true
                        victim.kill(silent = step % 2 == 0)
                    }
                }
                val buyers = nodes.subList(1, 1 + BUYERS)
                buyers.forEach { it.type("buy bike 2") }
                settle(35_000)
                checkMarket(5, buyers.associate { it.id to listOf(2) })
                assertTrue(running.any { it.id == read("bike")!!.owner.id }, "$name, step $step: has an owner")
            }
        } while (died)
        println("$name died at each of ${step - 1} steps")
        assertTrue(step > 10)
    }

    @Test
    fun `a buyer may die at any step`() = dieAtEveryStep("a buyer") { it[1] }

    @Test
    fun `the seller may die at any step`() = dieAtEveryStep("the seller") { it[0] }

    @Test
    fun `a replica may die at any step`() =
        dieAtEveryStep("a replica") { nodes ->
            nodes.drop(4).first { node -> node.node.status().listings.any { it.item == "bike" } }
        }

    @Test
    fun `an unclear result is reported as unclear and settled later`() =
        simulate(seed = 2) {
            val nodes = start(7)
            settle()
            nodes[0].run("list_item bike bike 5")
            val buyer = nodes.first { node -> node.node.status().listings.none { it.item == "bike" } }
            // The buyer is cut off at the moment when its change is on its way.
            var cut = false
            network.onSend = { host, text ->
                if (host === buyer.host && """"type":"ACCEPT"""" in text && !cut) {
                    cut = true
                    split(listOf(buyer), nodes - buyer)
                }
            }
            buyer.run("buy bike 2")
            assertTrue(cut)
            assertEquals("[MARKET-BUY-UNKNOWN] item_id:bike qty:2", buyer.lines.last { it.startsWith("[MARKET-BUY") })
            buyer.run("buy bike 1")
            assertEquals(
                "[ERROR] the result of the purchase of bike is still unknown",
                buyer.lines.last {
                    it.startsWith("[ERR")
                },
            )
            heal()
            settle(40_000)
            assertEquals(1, boughtBy(buyer))
            checkMarket(5, mapOf(buyer.id to listOf(2)))
        }

    @Test
    fun `wrong purchases change nothing`() =
        simulate {
            val nodes = start(5)
            settle()
            nodes[0].run("list_item bike bike 5")
            nodes[1].run("buy bike -2")
            nodes[1].run("buy bike 0")
            nodes[1].run("buy nothing 1")
            nodes[1].run("buy bike 6")
            nodes[1].run("list_item bike other 9")
            assertEquals(2, count("[ERROR] a quantity is a number"))
            assertEquals(1, count("[MARKET-BUY-FAIL] item_id:nothing reason:NOT_FOUND"))
            assertEquals(1, count("[MARKET-BUY-FAIL] item_id:bike reason:OUT_OF_STOCK"))
            assertEquals(1, count("[MARKET-LIST-FAIL] item_id:bike reason:ID_TAKEN"))
            assertEquals(5, read("bike")?.remaining)
            assertNull(read("other"))
        }

    private companion object {
        const val BUYERS = 3
    }
}
