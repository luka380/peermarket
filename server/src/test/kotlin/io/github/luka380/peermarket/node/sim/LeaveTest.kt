package io.github.luka380.peermarket.node.sim

import kotlinx.coroutines.delay
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class LeaveTest {
    @Test
    fun `a node that stops during a split does not leave the others too few to go on`() =
        simulate(seed = 2) {
            val nodes = start(5)
            settle(20_000)
            nodes[0].run("list_item bike bike 5")
            // Three of the five copies are here, which is just enough. Then one of these nodes stops.
            split(nodes.take(3), nodes.drop(3))
            settle(15_000)
            nodes[2].leave()
            settle(25_000)
            nodes[1].kill()
            heal()
            settle(60_000)
            assertEquals(5, read("bike")?.remaining)
            nodes[0].run("buy bike 5")
            assertEquals(1, count("[MARKET-BUY-SUCCESS] item_id:bike qty_bought:5 remaining_qty:0"))
        }

    @Test
    fun `also hundreds of listings are handed over quickly, completely, and once`() {
        for ((size, count) in listOf(3 to 300, 5 to 120, 8 to 40)) {
            simulate(seed = size.toLong()) {
                val nodes = start(size)
                settle(20_000)
                network.weather = Weather(minDelayMs = 20, maxDelayMs = 100)
                val seller = nodes[1]
                repeat(count) { seller.run("list_item bike-$it bike 5") }
                val began = now
                seller.leave()
                while (seller.host.running) delay(100)
                println("$size nodes, $count listings: stopping took ${now - began} ms")
                assertTrue(now - began < 25_000)
                assertFalse(seller.lines.any { "leaving" in it }, "nothing is left behind")
                settle(5_000)
                val found = nodes[0].node.search.find("bike").listings
                assertEquals(count, found.size)
                assertTrue(found.all { listing -> running.any { it.id == listing.owner.id } })
                settle(30_000)
                val announced =
                    lines.map { it.text }.filter { it.startsWith("[SYS-BACKUP-TAKEOVER]") }
                        .flatMap { it.substringAfter("item_ids:").split(',') }
                assertEquals(List(count) { "bike-$it" }.sorted(), announced.sorted(), "each is announced once")
                assertEquals(0, count("[SYS-WEAK-FAIL]"), "nobody had to suspect it")
            }
        }
    }

    @Test
    fun `a node that stops does not wait for listings it has lost before`() =
        simulate(seed = 9) {
            val nodes = start(6)
            settle(20_000)
            nodes[1].run("list_item bike bike 5")
            split(listOf(nodes[1]), nodes - nodes[1])
            settle(30_000)
            heal()
            settle(40_000)
            assertTrue(read("bike")!!.owner.id != nodes[1].id, "another node has taken over")
            val began = now
            nodes[1].leave()
            while (nodes[1].host.running) delay(100)
            assertTrue(now - began < 15_000, "stopping took ${now - began} ms")
        }

    @Test
    fun `a node that stops hands everything over first`() =
        simulate {
            start(6)
            settle()
            network.weather = Weather(minDelayMs = 20, maxDelayMs = 100)
            nodes[1].run("list_item bike bike 5")
            val began = now
            nodes[1].leave()
            while (nodes[1].host.running) delay(100)
            println("stopping took ${now - began} ms")
            settle(20_000)
            assertFalse(nodes[1].lines.any { "without having handed over" in it })
            assertEquals(0, count("[SYS-WEAK-FAIL]"), "nobody had to suspect it")
            assertEquals(1, count("[SYS-BACKUP-TAKEOVER] node:${nodes[1].id} item_ids:bike"))
            val listing = read("bike")!!
            assertEquals(5, listing.remaining)
            assertTrue(running.any { it.id == listing.owner.id })
        }
}
