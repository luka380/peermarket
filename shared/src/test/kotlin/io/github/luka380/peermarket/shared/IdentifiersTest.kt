package io.github.luka380.peermarket.shared

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class IdentifiersTest {
    @Test
    fun `arcs may pass the end of the ring`() {
        assertTrue(Ring.inArc(15u, start = 10u, end = 20u))
        assertTrue(Ring.inArc(20u, start = 10u, end = 20u))
        assertFalse(Ring.inArc(10u, start = 10u, end = 20u))
        assertTrue(Ring.inArc(3u, start = ULong.MAX_VALUE - 5u, end = 10u))
        assertFalse(Ring.inArc(11u, start = ULong.MAX_VALUE - 5u, end = 10u))
        assertTrue(Ring.inArc(99u, start = 7u, end = 7u), "a single node is responsible for everything")
    }

    @Test
    fun `positions are the same on every machine`() {
        // The first eight bytes of the SHA-256 of "abc", which is a published test value.
        assertEquals(0xba7816bf8f01cfeaUL, Ring.keyOf("abc"))
    }

    @Test
    fun `shards are spread evenly`() {
        val sizes = (0 until 6_400).groupingBy { Shards.of(ItemId("item-$it")) }.eachCount()
        assertEquals(Shards.COUNT, sizes.size)
        assertTrue(sizes.values.all { it in 50..150 }, "$sizes")
        val positions = (0 until Shards.COUNT).map(Shards::position)
        assertEquals(1, positions.zipWithNext { a, b -> Ring.distance(a, b) }.toSet().size)
    }

    @Test
    fun `an attempt under a newer group always wins`() {
        val a = NodeId("a")
        val b = NodeId("b")
        assertTrue(Ballot(2, 1, a) > Ballot(1, 99, b))
        assertTrue(Ballot(1, 2, a) > Ballot(1, 1, b))
        assertTrue(Ballot(1, 1, b) > Ballot(1, 1, a))
    }

    @Test
    fun `names that would break a printed line are refused`() {
        for (name in listOf("Red Bike", "bicikl 28\u2033", "Ż")) assertTrue(Limits.isName(name), name)
        for (name in listOf("", "  ", "a\"b", "a\nb", "x".repeat(101))) assertFalse(Limits.isName(name), name)
        for (id in listOf("", "a b", "-a", "a:b", "x".repeat(65))) assertFalse(Limits.isIdentifier(id), id)
    }
}
