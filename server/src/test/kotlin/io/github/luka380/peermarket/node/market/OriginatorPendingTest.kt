package io.github.luka380.peermarket.node.market

import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse

class OriginatorPendingTest {

    @Test fun `complete delivers value to register`() = runBlocking {
        val p = OriginatorPending<String>()
        val d = p.register("m-1")
        p.complete("m-1", "hi")
        assertEquals("hi", withTimeout(500) { d.await() })
    }

    @Test fun `complete on unknown msgId returns false`() {
        assertFalse(OriginatorPending<String>().complete("missing", "x"))
    }
}
