package io.github.luka380.peermarket.node.sim

import io.github.luka380.peermarket.shared.Ring
import kotlin.math.log2
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class TopologyTest {
    private class Measured(
        val nodes: Int,
        val hops: List<Int>,
        val neighbours: List<Int>,
        /** How much of all traffic goes through the busiest node, from 0 to 1. */
        val busiest: Double,
    )

    /** Checks that the ring is right and that questions reach the responsible node, and counts the hops. */
    private suspend fun SimCluster.measure(): Measured {
        val ring = running.sortedBy { it.node.self.key }
        for ((i, node) in ring.withIndex()) {
            val status = node.node.status()
            assertEquals(ring[(i + 1) % ring.size].id, status.successor, "successor of ${node.id}")
            assertEquals(ring[(i + ring.size - 1) % ring.size].id, status.predecessor, "predecessor of ${node.id}")
        }
        val sent = HashMap<Int, Int>()
        network.onSend =
            { host, text -> if ("\"FIND\"" in text || "\"FOUND\"" in text) sent.merge(host.port, 1, Int::plus) }
        val hops =
            List(QUESTIONS) {
                val key = random.nextLong().toULong()
                val found = running.random(random).node.locate(key)!!
                val responsible = ring.firstOrNull { it.node.self.key >= key } ?: ring.first()
                assertEquals(responsible.id, found.nodes.first().id)
                found.hops
            }
        network.onSend = { _, _ -> }
        val busiest = sent.values.max().toDouble() / sent.values.sum()
        return Measured(running.size, hops, running.map { it.node.status().neighbours.size }, busiest)
    }

    @Test
    fun `hops and neighbours grow with the logarithm of the number of nodes`() {
        val largest = System.getProperty("topology.largest", "64").toInt()
        val sizes = generateSequence(8) { it * 2 }.takeWhile { it <= largest }.toList()
        val results =
            sizes.map { size ->
                lateinit var measured: Measured
                simulate(seed = size.toLong()) {
                    start(1)
                    while (nodes.size < size) joinTogether(minOf(8, size - nodes.size))
                    settle(60_000)
                    measured = measure()
                }
                measured
            }
        println("nodes  hops avg/max  neighbours avg/max  busiest node")
        for (r in results) {
            val hops = "%.2f / %d".format(r.hops.average(), r.hops.max())
            val neighbours = "%.1f / %d".format(r.neighbours.average(), r.neighbours.max())
            println("%5d  %-12s  %-18s  %.1f %%".format(r.nodes, hops, neighbours, r.busiest * 100))
        }
        for (r in results) {
            assertTrue(r.hops.average() <= log2(r.nodes.toDouble()), "average hops with ${r.nodes} nodes")
            assertTrue(r.hops.max() <= 2 * log2(r.nodes.toDouble()), "most hops with ${r.nodes} nodes")
            assertTrue(r.neighbours.average() <= 2 * log2(r.nodes.toDouble()) + 3, "neighbours with ${r.nodes} nodes")
            // An even share would be 1/n. Some nodes have longer arcs of the ring, but none carries the network.
            assertTrue(r.busiest <= log2(r.nodes.toDouble()) / r.nodes, "share of the busiest of ${r.nodes} nodes")
        }
    }

    private companion object {
        const val QUESTIONS = 500
    }
}
