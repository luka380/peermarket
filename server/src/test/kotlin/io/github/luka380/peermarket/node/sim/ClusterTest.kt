package io.github.luka380.peermarket.node.sim

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class ClusterTest {
    @Test
    fun `nodes sell to each other`() =
        simulate {
            val nodes = start(8)
            settle()
            nodes[2].run("list_item bike bike 5")
            assertEquals(5, read("bike")?.remaining)
            nodes[5].run("buy bike 2")
            assertEquals(3, read("bike")?.remaining)
            assertTrue(count("[SYS-WEAK-FAIL]") == 0)
        }
}
