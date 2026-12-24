package io.github.luka380.peermarket.node.shard

import io.github.luka380.peermarket.shared.NodeId
import io.github.luka380.peermarket.shared.Peer
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class GroupPlanTest {
    private fun peers(names: String) = names.map { Peer(NodeId("$it"), "h", 1) }

    private fun next(current: String, target: String, gone: String = ""): String? =
        GroupPlan.next(peers(current), peers(target), 5) { it.value in gone }?.joinToString("") { it.id.value }

    @Test
    fun `nothing is done when the right nodes are there`() {
        assertNull(next("abcde", "abcde"))
        assertNull(next("abcde", "edcba"))
    }

    @Test
    fun `dead members are replaced`() {
        assertEquals("cdefg".toSet(), next("abcde", "cdefg", gone = "ab")?.toSet())
        assertEquals("abc".toSet(), next("abcde", "abc", gone = "de")?.toSet())
    }

    @Test
    fun `a group only shrinks if that makes it stronger`() {
        fun useful(current: String, next: String) =
            GroupPlan.isShrinkingUseful(peers(current), peers(next)) { it.value !in next }
        assertEquals(false, useful("abcde", "abcd"))
        assertEquals(true, useful("abcde", "abc"))
        assertEquals(true, useful("abcd", "abc"))
        assertEquals(false, useful("abc", "ab"))
    }

    @Test
    fun `a small cluster grows with its nodes`() {
        assertEquals("ab", next("a", "ab"))
        assertEquals("abc", next("ab", "abc"))
    }

    @Test
    fun `from any group to any other, those who stay are always a majority`() {
        val random = Random(1)
        repeat(2_000) {
            val all = ('a'..'l').toList()
            var current = all.shuffled(random).take(random.nextInt(2, 6)).joinToString("")
            val target = all.shuffled(random).take(5).joinToString("")
            var steps = 0
            while (true) {
                val next = next(current, target) ?: break
                val stay = next.count { it in current }
                assertTrue(stay * 2 > next.length, "$current to $next")
                current = next
                assertTrue(++steps < 10, "it comes to an end")
            }
            assertEquals(target.toSet(), current.toSet())
        }
    }
}
