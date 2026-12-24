package io.github.luka380.peermarket.shared

/** Logical time: if one event could have influenced another, it has the smaller timestamp. */
class LamportClock {
    var time = 0L
        private set

    /** Time of a new local event. */
    fun tick(): Long = ++time

    /** Takes over the time of a received message. */
    fun observe(remote: Long) {
        // A made-up time close to the maximum would make the clock overflow.
        if (remote in time..MAX_STEP + time) time = remote
        time++
    }

    private companion object {
        const val MAX_STEP = 1L shl 40
    }
}
