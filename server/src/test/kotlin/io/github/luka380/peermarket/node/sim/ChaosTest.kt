package io.github.luka380.peermarket.node.sim

import io.github.luka380.peermarket.shared.NodeId
import kotlinx.coroutines.delay
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Lets a cluster work under random failures and then compares every answer that any buyer has received with a simple
 * model of a market. `./gradlew :server:chaos` runs many more seeds, and with `-Pseed=N` a single one.
 */
class ChaosTest {
    private class Offer(val item: String, val stock: Int)

    private class Run(private val cluster: SimCluster, private val steps: Int) {
        private val random = cluster.random
        private val waitingBuyers = Regex(""""tickets":\[[^]]*]""")
        private val offers = ArrayList<Offer>()
        private val quantities = HashMap<NodeId, MutableList<Int>>()

        /** Nodes that may still die before the cluster has had the time to replace the last ones. */
        private var deathsLeft = 2

        suspend fun run() =
            with(cluster) {
                if (random.nextInt(3) == 0) breakMutex()
                start(random.nextInt(6, 11))
                settle()
                repeat(3) { offer() }
                repeat(steps) {
                    if (random.nextInt(6) ==
                        0
                    ) {
                        buyTogether()
                    } else {
                        repeat(random.nextInt(4)) { buy(offers.random(random)) }
                    }
                    if (random.nextInt(4) == 0) fail()
                    recover()
                    delay(random.nextLong(200, 3_000))
                }
                calm()
                settle(150_000)
                check()
            }

        /**
         * Nobody hears of the other buyers any more, so all of them buy at the same time. The mutex is there for the
         * order. That nothing is sold twice must not depend on it.
         */
        private fun SimCluster.breakMutex() {
            print("without mutex, ")
            network.falsify = { it.replace(waitingBuyers, "\"tickets\":[]") }
        }

        private suspend fun SimCluster.offer() {
            val offer = Offer("item-${offers.size}", random.nextInt(1, 80))
            val seller = running.random(random)
            seller.run("list_item ${offer.item} ${offer.item} ${offer.stock}")
            assertTrue(seller.lines.any { it.startsWith("[MARKET-LIST] item_id:${offer.item} ") })
            offers += offer
        }

        private fun SimCluster.buyTogether() {
            val offer = offers.random(random)
            repeat(running.size) { buy(offer) }
        }

        private fun SimCluster.buy(offer: Offer) {
            val buyer = running.filter { it.node.joined && !it.leaving }.randomOrNull(random) ?: return
            val before = buyer.lines.count { it.startsWith("[MUTEX-REQUEST]") }
            val quantity = random.nextInt(1, 4)
            // While an earlier purchase is unsettled or waiting, the order would be hard to follow here.
            if (quantities[buyer.id].orEmpty().size > before || buyer.busy) return
            quantities.getOrPut(buyer.id) { ArrayList() } += quantity
            buyer.type("buy ${offer.item} $quantity")
        }

        private suspend fun SimCluster.fail() {
            when (random.nextInt(11)) {
                // The attacker of the assignment picks two nodes at once, best of all two with copies of one listing.
                0 -> {
                    val item = offers.random(random).item
                    val holders = running.filter { node -> node.node.status().listings.any { it.item == item } }
                    holders.shuffled(random).take(2).forEach { if (mayDie()) it.kill() }
                }

                1 -> if (mayDie()) running.random(random).kill()

                2 -> {
                    val leaver = running.filter { it.node.joined && !it.leaving }.random(random)
                    if (mayDie()) leaver.leave()
                }

                3 -> if (running.size < 14) joinLater()

                4 -> {
                    val shuffled = running.shuffled(random)
                    val cut = random.nextInt(1, shuffled.size)
                    split(shuffled.take(cut), shuffled.drop(cut))
                }

                5 -> running.random(random).host.frozen = true
                6 -> atTheWorstMoment { if (mayDie()) it.kill() }
                7, 8 -> atTheWorstMoment { split(listOf(it), nodes - it) }

                else -> {
                    network.weather =
                        Weather(
                            maxDelayMs = random.nextLong(20, 1_200),
                            loss = random.nextDouble(0.25),
                            duplicates = random.nextDouble(0.3),
                        )
                }
            }
        }

        /** Strikes the next node that is just sending a change, so nobody can tell whether the change will happen. */
        private fun SimCluster.atTheWorstMoment(strike: (SimCluster.SimNode) -> Unit) {
            var sent = 0
            val after = random.nextInt(1, 6)
            network.onSend = { host, text ->
                if (host.running && """"type":"ACCEPT"""" in text && ++sent == after) {
                    network.onSend = { _, _ -> }
                    strike(nodes.first { it.host === host })
                }
            }
        }

        private fun SimCluster.mayDie(): Boolean = running.count { it.node.joined } > 6 && deathsLeft-- > 0

        private suspend fun SimCluster.recover() {
            if (random.nextInt(8) == 0) heal()
            if (random.nextInt(4) == 0) thaw()
            if (random.nextInt(6) == 0) network.weather = Weather()
            if (deathsLeft <= 0 && random.nextInt(8) == 0) {
                // The assignment allows two deaths in five minutes. The cluster gets less time than that.
                calm()
                delay(60_000)
                deathsLeft = 2
                while (running.size < 8) join()
            }
        }

        private fun SimCluster.calm() {
            network.onSend = { _, _ -> }
            network.weather = Weather()
            heal()
            thaw()
        }

        private fun SimCluster.thaw() = nodes.forEach { it.host.frozen = false }

        private suspend fun SimCluster.check() {
            val purchases = History.purchases(lines, quantities)
            for (offer in offers) {
                val copies = running.flatMap { it.node.status().listings }.filter { it.item == offer.item }
                assertEquals(1, copies.toSet().size, "all copies of ${offer.item} are equal: $copies")
                assertEquals(minOf(5, running.size), copies.size, "copies of ${offer.item}")
                val stock = read(offer.item)!!
                assertEquals(offer.stock.toLong(), stock.remaining + stock.sold, "nothing of ${offer.item} is lost")
                val own = purchases.filter { it.item == offer.item }
                assertTrue(
                    SimpleMarket.explains(offer.stock, own, stock.remaining),
                    "no order of the purchases explains the answers for ${offer.item}, stock ${offer.stock} to " +
                        "${stock.remaining}:\n" + own.sortedBy { it.requested }.joinToString("\n"),
                )
                assertTrue(running.any { it.id == stock.owner.id }, "${offer.item} belongs to a running node")
            }
            for (node in running) {
                assertTrue(
                    purchases.none { it.buyer == node.id && it.answer == PurchaseRecord.Answer.Open },
                    "${node.id} has settled all its purchases",
                )
            }
            val answers = purchases.groupingBy { it.answer::class.simpleName }.eachCount()
            val unclear = lines.count { it.text.startsWith("[MARKET-BUY-UNKNOWN]") }
            println(
                "${nodes.size} nodes, ${nodes.size - running.size} ended, ${purchases.size} purchases, $unclear unclear at first: $answers",
            )
        }
    }

    @Test
    fun `answers are right whatever happens`() {
        val single = System.getProperty("chaos.seed")?.toLong()
        val first = System.getProperty("chaos.first", "1").toLong()
        val seeds = if (single !=
            null
        ) {
            listOf(single)
        } else {
            List(System.getProperty("chaos.runs", "15").toInt()) { first + it }
        }
        val steps = System.getProperty("chaos.steps", "60").toInt()
        val failed = ArrayList<Long>()
        for (seed in seeds) {
            try {
                print("seed $seed: ")
                simulate(seed) { Run(this, steps).run() }
            } catch (e: Throwable) {
                if (single != null) throw e
                println("seed $seed FAILED: ${e.message}")
                failed += seed
            }
        }
        assertTrue(
            failed.isEmpty(),
            "failed seeds: $failed, repeat one with ./gradlew :server:chaos -Pseed=${failed.firstOrNull()}",
        )
    }
}
