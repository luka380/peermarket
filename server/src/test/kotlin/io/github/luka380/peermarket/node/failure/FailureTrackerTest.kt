package io.github.luka380.peermarket.node.failure

import io.github.luka380.peermarket.shared.id.NodeId
import java.util.concurrent.atomic.AtomicLong
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class FailureTrackerTest {

    @Test fun `recordSeen updates timestamp`() {
        val clock = AtomicLong(0L)
        val tracker = FailureTracker(clockNanos = clock::get)
        clock.set(1_000_000_000L)
        tracker.recordSeen(NodeId("a"))
        assertEquals(1_000_000_000L, tracker.lastSeen(NodeId("a")))
    }

    @Test fun `staleMs returns elapsed milliseconds since recordSeen`() {
        val clock = AtomicLong(0L)
        val tracker = FailureTracker(clockNanos = clock::get)
        clock.set(0L)
        tracker.recordSeen(NodeId("a"))
        clock.set(5_000_000L) // 5ms later in nanos
        assertEquals(5L, tracker.staleMs(NodeId("a")))
    }

    @Test fun `staleMs returns null for unknown peer`() {
        assertNull(FailureTracker().staleMs(NodeId("unknown")))
    }

    @Test fun `forget removes the entry`() {
        val tracker = FailureTracker()
        tracker.recordSeen(NodeId("a"))
        tracker.forget(NodeId("a"))
        assertNull(tracker.lastSeen(NodeId("a")))
    }

    @Test fun `concurrent recordSeen converges`() {
        val tracker = FailureTracker()
        val threads = List(8) { i ->
            Thread { repeat(1000) { tracker.recordSeen(NodeId("a")) } }
        }
        threads.forEach { it.start() }
        threads.forEach { it.join() }
        assertTrue(tracker.lastSeen(NodeId("a")) != null)
    }
}
