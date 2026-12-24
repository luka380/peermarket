package io.github.luka380.peermarket.node.topology

import io.github.luka380.peermarket.shared.id.NodeId
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.test.assertFalse

class RingKeyTest {

    @Test fun `key is deterministic`() {
        assertEquals(RingKey.of(NodeId("alpha")), RingKey.of(NodeId("alpha")))
    }

    @Test fun `different inputs yield different keys`() {
        assertTrue(RingKey.of(NodeId("alpha")) != RingKey.of(NodeId("beta")))
    }

    @Test fun `forward distance wraps modulo 2pow64`() {
        val a = ULong.MAX_VALUE - 5UL
        val b = 5UL
        assertEquals(11UL, RingKey.forwardDistance(a, b))
        assertEquals(ULong.MAX_VALUE - 10UL, RingKey.forwardDistance(b, a))
    }

    @Test fun `between is exclusive of start inclusive of end clockwise`() {
        assertTrue(RingKey.betweenClockwise(20UL, start = 10UL, endInclusive = 50UL))
        assertFalse(RingKey.betweenClockwise(10UL, start = 10UL, endInclusive = 50UL))
        assertTrue(RingKey.betweenClockwise(50UL, start = 10UL, endInclusive = 50UL))
        val s = ULong.MAX_VALUE - 5UL
        assertTrue(RingKey.betweenClockwise(0UL, start = s, endInclusive = 5UL))
        assertFalse(RingKey.betweenClockwise(s, start = s, endInclusive = 5UL))
        assertFalse(RingKey.betweenClockwise(10UL, start = s, endInclusive = 5UL))
    }
}
