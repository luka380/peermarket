package io.github.luka380.peermarket.shared

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class LamportClockTest {
    @Test
    fun `an event after a message has a later time than the message`() {
        val sender = LamportClock()
        val receiver = LamportClock()
        repeat(5) { sender.tick() }
        val sent = sender.tick()
        receiver.observe(sent)
        assertTrue(receiver.tick() > sent)
        val before = receiver.time
        receiver.observe(1)
        assertTrue(receiver.time > before, "time never goes back")
    }

    @Test
    fun `a made-up time cannot break the clock`() {
        val clock = LamportClock()
        clock.observe(Long.MAX_VALUE)
        clock.observe(-5)
        assertEquals(3, clock.tick())
    }
}
