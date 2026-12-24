package io.github.luka380.peermarket.node.sim

import io.github.luka380.peermarket.shared.Shards
import kotlinx.coroutines.delay
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class MarketTest {
    private fun SimCluster.news(node: SimCluster.SimNode): List<String> =
        node.lines.filter { it.startsWith("[MARKET-NOTIFICATION]") }.map { it.substringAfter("item_id:") }

    @Test
    fun `subscribers hear of every new listing exactly once, whatever the weather`() =
        simulate(seed = 3) {
            val nodes = start(8)
            settle()
            nodes[1].run("list_item old old 1")
            val address = "sim:${nodes[1].port}"
            nodes.drop(4).forEach { it.run("subscribe $address") }
            network.weather = Weather(maxDelayMs = 700, loss = 0.3, duplicates = 0.3)
            repeat(12) { nodes[1].run("list_item new-$it new 1") }
            network.weather = Weather()
            settle(15_000)
            for (node in nodes.drop(4)) assertEquals(List(12) { "new-$it" }, news(node))
            assertTrue(news(nodes[2]).isEmpty())

            nodes[4].run("unsubscribe $address")
            nodes[1].run("list_item last last 1")
            settle()
            assertEquals(12, news(nodes[4]).size)
            assertEquals("last", news(nodes[5]).last())
        }

    @Test
    fun `subscriptions outlive a split and a restart of the seller`() =
        simulate(seed = 4) {
            val nodes = start(8)
            settle()
            val seller = nodes[1]
            nodes[5].run("subscribe sim:${seller.port}")
            split(listOf(nodes[5]), nodes - nodes[5])
            nodes[2].run("list_item other other 1")
            seller.run("list_item during during 1")
            settle(30_000)
            assertTrue(news(nodes[5]).isEmpty())
            heal()
            settle(60_000)
            assertEquals(listOf("during"), news(nodes[5]))

            seller.kill()
            settle(20_000)
            val again = restart(seller)
            settle()
            again.run("list_item again again 1")
            settle(20_000)
            assertEquals(listOf("during", "again"), news(nodes[5]))
            assertEquals(
                "[MARKET-NOTIFICATION] node:${again.id} posted item_id:again",
                nodes[5].lines.last {
                    "NOTIF" in
                        it
                },
            )
        }

    @Test
    fun `wrong subscriptions are refused with a reason`() =
        simulate {
            val nodes = start(3)
            settle()
            nodes[0].run("subscribe sim:9999")
            nodes[0].run("subscribe sim:${nodes[0].port}")
            nodes[0].run("unsubscribe sim:${nodes[1].port}")
            assertEquals(
                listOf(
                    "[MARKET-SUBSCRIBE-FAIL] address:sim:9999 reason:UNREACHABLE",
                    "[MARKET-SUBSCRIBE-FAIL] address:sim:${nodes[0].port} reason:THIS_IS_MYSELF",
                    "[ERROR] not subscribed",
                ),
                nodes[0].lines.takeLast(3),
            )
        }

    @Test
    fun `search finds parts of names in the whole network, in bad weather too`() =
        simulate(seed = 5) {
            val nodes = start(10)
            settle()
            val names = listOf("Red Bike", "blue bike", "Boat", "Motorbike")
            names.forEachIndexed { i, name -> nodes[i].run("list_item id-$i \"$name\" ${i + 1}") }
            network.weather = Weather(maxDelayMs = 500, loss = 0.2, duplicates = 0.2)
            nodes[9].run("search bike")
            val lines = nodes[9].lines.takeLast(4)
            assertEquals(
                "[MARKET-SEARCH-RESULT] item_id:id-0 name:\"Red Bike\" qty:1 owner_id:${nodes[0].id}",
                lines[0],
            )
            assertEquals(
                listOf("id-0", "id-1", "id-3"),
                lines.dropLast(1).map {
                    it.substringAfter("item_id:").substringBefore(' ')
                },
            )
            assertEquals("[MARKET-SEARCH-DONE] name:\"bike\" results:3 missing_shards:0", lines.last())
        }

    @Test
    fun `search never shows old stock, and says when it could not ask everybody`() =
        simulate(seed = 6) {
            val nodes = start(9)
            settle()
            nodes[0].run("list_item bike bike 9")
            val lonely = nodes[8]
            split(listOf(lonely), nodes - lonely)
            delay(1_000)
            nodes[1].run("buy bike 4")
            lonely.run("search bike")
            val missing = lonely.lines.last().substringAfter("missing_shards:").toInt()
            assertTrue(missing > 0, "alone it cannot know everything")
            nodes[2].run("search bike")
            assertTrue(nodes[2].lines.any { it.startsWith("[MARKET-SEARCH-RESULT] item_id:bike name:\"bike\" qty:5 ") })
        }

    @Test
    fun `one copy is not enough for a complete search, because it may be old`() =
        simulate(seed = 6) {
            val nodes = start(5)
            settle(20_000)
            nodes[0].run("list_item bike bike 9")
            settle(5_000)
            // With five nodes, everybody has a copy of everything.
            val lonely = nodes[4]
            split(listOf(lonely), nodes - lonely)
            nodes[1].run("buy bike 4")
            val result = lonely.node.search.find("bike")
            assertEquals(9, result.listings.single().remaining, "it cannot know of the purchase")
            assertEquals((0 until Shards.COUNT).toSet(), result.missingShards, "so it must not say it is sure")
        }

    @Test
    fun `a node that is alone can do everything`() =
        simulate {
            val node = start(1).single()
            node.run("list_item bike bike 3")
            node.run("buy bike 2")
            node.run("search bike")
            assertEquals(1, read("bike")?.remaining)
            node.run("stop")
            settle()
            assertTrue(running.isEmpty())
        }

    @Test
    fun `a listing is confirmed only when a second node has it`() =
        simulate(seed = 8) {
            val nodes = start(2)
            // Right after the start, all shards are still at the first node.
            nodes[1].run("list_item bike bike 3")
            assertEquals(1, count("[MARKET-LIST] item_id:bike"))
            assertEquals(2, nodes.count { node -> node.node.status().listings.any { it.item == "bike" } })
        }

    @Test
    fun `everybody may stop, one after the other`() =
        simulate(seed = 7) {
            val nodes = start(7)
            settle()
            repeat(5) { nodes[it].run("list_item item-$it item-$it 5") }
            for (node in nodes.dropLast(1)) {
                node.leave()
                settle(20_000)
                repeat(5) { assertEquals(5, read("item-$it")?.remaining, "item-$it, after ${node.id} has left") }
            }
            assertEquals(0, count("[SYS-STRONG-FAIL]"))
        }
}
