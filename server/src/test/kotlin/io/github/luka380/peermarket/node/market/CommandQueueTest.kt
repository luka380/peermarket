package io.github.luka380.peermarket.node.market

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.Test
import kotlin.test.assertEquals

class CommandQueueTest {
    @Test
    fun executes_serially_and_in_submission_order() {
        val scope = CoroutineScope(Dispatchers.Default)
        val q = CommandQueue(scope)
        val order = CopyOnWriteArrayList<Int>()
        val active = AtomicInteger(0)
        val maxConcurrent = AtomicInteger(0)
        val latch = CountDownLatch(20)
        repeat(20) { i ->
            q.submit {
                val cur = active.incrementAndGet()
                maxConcurrent.updateAndGet { maxOf(it, cur) }
                delay(3)
                order += i
                active.decrementAndGet()
                latch.countDown()
            }
        }
        check(latch.await(5, TimeUnit.SECONDS)) { "did not finish in time" }
        assertEquals(1, maxConcurrent.get())
        assertEquals((0 until 20).toList(), order.toList())
        scope.cancel()
    }
}
