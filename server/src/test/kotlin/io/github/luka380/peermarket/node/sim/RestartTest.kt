package io.github.luka380.peermarket.node.sim

import kotlinx.coroutines.delay
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** What happens around the bootstrap server when whole networks end, or are cut off from it. */
class RestartTest {
    private fun SimCluster.assertOneNetwork() = assertEquals(1, running.map { it.node.networkId }.toSet().size)

    @Test
    fun `when all nodes have ended, they form a new network at the same addresses`() {
        for (count in listOf(1, 2, 5, 8)) {
            for (withFile in listOf(true, false)) {
                simulate(seed = count.toLong()) {
                    enterTogether(List(count) { create() })
                    settle(5_000)
                    running[0].run("list_item bike bike 5")
                    running.forEach { it.kill(silent = false) }
                    bootstrap.restart(withFile)
                    enterTogether(nodes.take(count).map { again(it) }, limitMs = 30_000)
                    settle(5_000)
                    assertOneNetwork()
                    assertNull(read("bike"), "the market is new")
                    running[0].run("list_item bike bike 7")
                    assertEquals(7, read("bike")?.remaining)
                }
            }
        }
    }

    @Test
    fun `newcomers wait while the bootstrap server is cut off from the network, and join it afterwards`() =
        simulate(seed = 3) {
            enterTogether(List(8) { create() })
            settle()
            nodes[0].run("list_item bike bike 5")
            nodes[7].kill(silent = false)
            val rest = nodes.take(7)
            val again = again(nodes[7])
            val stranger = create()
            split(listOf(again, stranger), rest)
            listOf(again, stranger).forEach { it.enter() }
            settle(75_000)
            assertTrue(!again.node.joined && !stranger.node.joined, "a second network must not begin")
            assertTrue(stranger.lines.any { "none of them can be reached" in it })
            heal()
            waitUntilJoined(listOf(again, stranger), limitMs = 20_000)
            // One of those that were cut off, too.
            nodes[6].kill(silent = false)
            enterTogether(listOf(again(nodes[6])), limitMs = 20_000)
            settle()
            assertOneNetwork()
            assertEquals(5, read("bike", by = stranger)?.remaining)
        }

    @Test
    fun `a bootstrap server without memory soon hears of the network again`() =
        simulate(seed = 4) {
            enterTogether(List(6) { create() })
            settle()
            bootstrap.restart(withFile = false)
            assertTrue(bootstrap.known.isEmpty())
            settle(80_000)
            assertTrue(bootstrap.known.isNotEmpty())
            enterTogether(listOf(create()), limitMs = 20_000)
            assertOneNetwork()
        }

    @Test
    fun `one node that uses the bootstrap server is enough for it to hear of the network again`() {
        // Its place on the ring must not matter, so each node is the one in turn.
        for (user in 0..<6) {
            simulate(seed = user.toLong()) {
                start(6)
                nodes[user].enter()
                settle(20_000)
                bootstrap.restart(withFile = false)
                settle(90_000)
                assertTrue(bootstrap.known.isNotEmpty(), "only node $user uses the bootstrap server")
                enterTogether(listOf(create()), limitMs = 20_000)
                assertOneNetwork()
            }
        }
    }

    @Test
    fun `the bootstrap server hears once a minute from the whole network, whoever uses it`() {
        for (users in listOf(1, 4, 12)) {
            simulate(seed = users.toLong()) {
                start(12)
                nodes.shuffled(random).take(users).forEach { it.enter() }
                settle(60_000)
                val before = bootstrap.registrations
                settle(20 * 60_000)
                assertTrue(
                    bootstrap.registrations - before in 17..23,
                    "$users users: ${bootstrap.registrations - before}",
                )
            }
        }
    }

    @Test
    fun `whoever stops is no longer a contact`() =
        simulate(seed = 5) {
            enterTogether(List(3) { create() })
            settle()
            for (node in nodes.toList()) {
                node.leave()
                while (node.host.running) delay(100)
                assertTrue(bootstrap.known.none { it.port == node.port })
            }
            enterTogether(listOf(create()), limitMs = 5_000)
        }

    @Test
    fun `nobody goes on looking for a dead node at an address where another one answers by now`() =
        simulate {
            val nodes = start(5)
            settle(20_000)
            nodes[2].kill(silent = true)
            settle(30_000)
            restart(nodes[2])
            settle(60_000)
            network.attempts.clear()
            settle(60_000)
            assertEquals(0, network.attempts.count { it == nodes[2].port })
        }
}
