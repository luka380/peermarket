package io.github.luka380.peermarket.node.config

/** Settings that can be changed while a node runs, with `set` or from the desktop app. */
class Settings(
    weakFailMs: Long = 4_000,
    strongFailMs: Long = 10_000,
    slowLinkMs: Long = 500,
    simulateLatency: Boolean = false,
    latencyMinMs: Int = 20,
    latencyMaxMs: Int = 80,
    latencyJitterMs: Int = 20,
) {
    /** Silence after which a node is suspected. */
    var weakFailMs = weakFailMs
        private set

    /** Silence after which a suspected node is given up, if another node confirms it. */
    var strongFailMs = strongFailMs
        private set

    /** Links with a longer round trip are used only when there is no other way forward. */
    var slowLinkMs = slowLinkMs
        private set
    var simulateLatency = simulateLatency
        private set
    var latencyMinMs = latencyMinMs
        private set
    var latencyMaxMs = latencyMaxMs
        private set
    var latencyJitterMs = latencyJitterMs
        private set

    init {
        check()
    }

    /** Pause between two signs of life. Several of them have to be missed before a node is suspected. */
    val heartbeatMs: Long get() = (weakFailMs / 4).coerceIn(50, 1_000)

    fun all(): Map<String, String> =
        linkedMapOf(
            WEAK to weakFailMs.toString(),
            STRONG to strongFailMs.toString(),
            SLOW to slowLinkMs.toString(),
            SIMULATE to simulateLatency.toString(),
            MIN to latencyMinMs.toString(),
            MAX to latencyMaxMs.toString(),
            JITTER to latencyJitterMs.toString(),
        )

    fun set(key: String, value: String) {
        val before = all()
        try {
            assign(key, value)
            check()
        } catch (e: ConfigError) {
            before.forEach(::assign)
            throw e
        }
    }

    private fun assign(key: String, value: String) {
        fun number() = value.toIntOrNull() ?: throw ConfigError("$key must be a number")
        when (key) {
            WEAK -> weakFailMs = number().toLong()
            STRONG -> strongFailMs = number().toLong()
            SLOW -> slowLinkMs = number().toLong()

            SIMULATE -> {
                simulateLatency = value.toBooleanStrictOrNull() ?: throw ConfigError("$key must be true or false")
            }

            MIN -> latencyMinMs = number()
            MAX -> latencyMaxMs = number()
            JITTER -> latencyJitterMs = number()
            else -> throw ConfigError("there is no setting $key, only ${all().keys.joinToString()}")
        }
    }

    private fun check() {
        if (weakFailMs < 500) throw ConfigError("$WEAK must be at least 500")
        if (strongFailMs <= weakFailMs) throw ConfigError("$STRONG must be larger than $WEAK")
        if (slowLinkMs < 1) throw ConfigError("$SLOW must be positive")
        if (latencyMinMs < 0 || latencyMaxMs < latencyMinMs || latencyMaxMs > MAX_LATENCY_MS) {
            throw ConfigError("$MIN and $MAX must be between 0 and $MAX_LATENCY_MS, the smaller one first")
        }
        if (latencyJitterMs !in 0..MAX_LATENCY_MS) throw ConfigError("$JITTER must be between 0 and $MAX_LATENCY_MS")
    }

    private companion object {
        const val WEAK = "failure.weakMs"
        const val STRONG = "failure.strongMs"
        const val SLOW = "routing.slowLinkMs"
        const val SIMULATE = "latency.simulate"
        const val MIN = "latency.minMs"
        const val MAX = "latency.maxMs"
        const val JITTER = "latency.jitterMs"
        const val MAX_LATENCY_MS = 5_000
    }
}
