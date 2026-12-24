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

        /** Listings that nobody buys. They only make it harder to leave, and to replace a dead node. */
        private var many = 0

        /** The names of the listings of a new market after a restart must not be mixed up with the old ones. */
        private var life = 1

        /** Nodes that may still die before the cluster has had the time to replace the last ones. */
        private var deathsLeft = 2

        suspend fun run() =
            with(cluster) {
                if (random.nextInt(3) == 0) breakMutex()
                enterTogether(List(random.nextInt(6, 11)) { create() })
                live(steps)
                if (random.nextInt(3) == 0) {
                    startAgain()
                    live(steps / 3)
                }
                val ended = nodes.size - running.size
                println("${nodes.size} nodes, $ended ended, $life lives, $many extra listings, $summary")
            }

        private var summary = ""

        private suspend fun SimCluster.live(steps: Int) {
            settle()
            repeat(3) { offer() }
            if (random.nextInt(4) == 0) offerMany(random.nextInt(50, 150))
            repeat(steps) {
                if (random.nextInt(6) == 0) {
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

        /** Every node ends, and some start at the same addresses again. Their market is new and empty. */
        private suspend fun SimCluster.startAgain() {
            life++
            offers.clear()
            many = 0
            deathsLeft = 2
            val old = running
            for (node in old) {
                node.kill(silent = false)
                delay(random.nextLong(1_000))
            }
            if (random.nextBoolean()) bootstrap.restart(withFile = true)
            val fresh = old.shuffled(random).take(random.nextInt(6, 8)).map { again(it) }
            fresh.forEach { it.enter() }
            if (random.nextInt(3) == 0) {
                split(fresh.take(1), fresh.drop(1), bootstrapIn = random.nextInt(2))
                delay(random.nextLong(30_000))
                heal()
            }
            // A machine of the old network that is switched off cannot be told from one that is cut off, so it may take
            // ten minutes until the bootstrap server lets a new network start.
            waitUntilJoined(fresh, limitMs = 700_000)
            while (running.size < 7) enterTogether(listOf(create()))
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
            val offer = Offer("item-$life-${offers.size}", random.nextInt(1, 80))
            val seller = running.random(random)
            seller.run("list_item ${offer.item} ${offer.item} ${offer.stock}")
            assertTrue(seller.lines.any { it.startsWith("[MARKET-LIST] item_id:${offer.item} ") })
            offers += offer
        }

        private suspend fun SimCluster.offerMany(count: Int) {
            val seller = running.random(random)
            repeat(count) { seller.run("list_item many-$life-$it many-$life 1") }
            many = seller.lines.count { it.startsWith("[MARKET-LIST] item_id:many-$life-") }
            // Usually it is this one that leaves, and has to hand over all of them.
            if (random.nextBoolean() && mayDie()) seller.leave()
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

                3 -> if (running.size < 14) create().enter()

                4 -> {
                    val shuffled = running.shuffled(random)
                    val cut = random.nextInt(1, shuffled.size)
                    split(shuffled.take(cut), shuffled.drop(cut), bootstrapIn = random.nextInt(2))
                }

                5 -> running.random(random).host.frozen = true
                6 -> atTheWorstMoment { if (mayDie()) it.kill() }
                7, 8 -> atTheWorstMoment { split(listOf(it), nodes - it, bootstrapIn = random.nextInt(2)) }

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
                while (running.size < 8) enterTogether(listOf(create()))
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
            checkMany()
            checkTakeovers()
            checkEntrance()
            val answers = purchases.groupingBy { it.answer::class.simpleName }.eachCount()
            val unclear = lines.count { it.text.startsWith("[MARKET-BUY-UNKNOWN]") }
            summary = "${purchases.size} purchases, $unclear unclear at first: $answers"
        }

        private suspend fun SimCluster.checkMany() {
            val result = running.random(random).node.search.find("many-$life")
            assertEquals(emptySet(), result.missingShards)
            assertEquals(many, result.listings.size, "extra listings")
            val alive = running.map { it.id }.toSet()
            assertEquals(emptySet(), result.listings.map { it.owner.id }.toSet() - alive, "owners that have ended")
        }

        /** Whoever takes over a listing says so once. Only an owner that got it back can lose it a second time. */
        private fun SimCluster.checkTakeovers() {
            val taken =
                lines.filter { it.text.startsWith("[SYS-BACKUP-TAKEOVER]") }.flatMap { line ->
                    val previous = line.text.substringAfter("node:").substringBefore(' ')
                    line.text.substringAfter("item_ids:").split(',').map { Triple(it, previous, line.node.value) }
                }
            for ((change, times) in taken.groupingBy { it.first to it.second }.eachCount()) {
                val (item, previous) = change
                val gained = taken.count { it.first == item && it.third == previous }
                assertTrue(times <= 1 + gained, "$item was taken over from $previous $times times")
            }
        }

        /** All are in one network again, and newcomers still find it. */
        private suspend fun SimCluster.checkEntrance() {
            enterTogether(listOf(create()), limitMs = 30_000)
            assertEquals(1, running.map { it.node.networkId }.toSet().size, "one network")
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
