package io.github.luka380.peermarket.shared.time

import java.util.concurrent.atomic.AtomicLong

/**
 * Lamport clock.
 *   - tick()        — local event, returns the new value.
 *   - observe(rTs)  — on receive, clock = max(clock, rTs) + 1.
 */
class LamportClock(initial: Long = 0L) {
    private val v = AtomicLong(initial)

    fun now(): Long = v.get()

    fun tick(): Long = v.incrementAndGet()

    fun observe(remote: Long): Long {
        while (true) {
            val cur = v.get()
            val next = maxOf(cur, remote) + 1
            if (v.compareAndSet(cur, next)) return next
        }
    }
}
