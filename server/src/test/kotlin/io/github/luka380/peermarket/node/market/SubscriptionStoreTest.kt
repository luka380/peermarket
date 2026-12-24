package io.github.luka380.peermarket.node.market

import io.github.luka380.peermarket.node.transport.PeerAddress
import kotlin.test.Test
import kotlin.test.assertEquals

class SubscriptionStoreTest {

    @Test fun `add is idempotent by host port pair`() {
        val s = SubscriptionStore()
        s.add(PeerAddress("a", "1.1.1.1", 7001))
        s.add(PeerAddress("a", "1.1.1.1", 7001))
        assertEquals(1, s.snapshot().size)
    }

    @Test fun `remove drops the entry`() {
        val s = SubscriptionStore()
        val p = PeerAddress("a", "1.1.1.1", 7001)
        s.add(p); s.remove(p)
        assertEquals(0, s.snapshot().size)
    }

    @Test fun `multiple distinct subscribers coexist`() {
        val s = SubscriptionStore()
        s.add(PeerAddress("a", "1.1.1.1", 7001))
        s.add(PeerAddress("b", "1.1.1.2", 7001))
        assertEquals(2, s.snapshot().size)
    }
}
