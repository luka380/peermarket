package io.github.luka380.peermarket.node.control

import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.channels.Channel
import io.github.luka380.peermarket.node.log.MarketLogger
import java.util.concurrent.CopyOnWriteArrayList

/**
 * Intercepts MarketLogger output. Every line goes to stdout (preserved
 * for scripts) and to every attached control session's outbound
 * channel.
 *
 * `install()` replaces `MarketLogger.sink`. Idempotent.
 */
object ControlSink {

    private val subscribers = CopyOnWriteArrayList<Channel<String>>()
    @Volatile private var installed = false

    fun install() {
        if (installed) return
        installed = true
        val previous = MarketLogger.sink
        MarketLogger.sink = { line ->
            previous(line)
            for (ch in subscribers) {
                ch.trySend(line)
            }
        }
    }

    fun subscribe(): Channel<String> {
        val ch = Channel<String>(capacity = 1024, onBufferOverflow = BufferOverflow.DROP_OLDEST)
        subscribers.add(ch)
        return ch
    }

    fun unsubscribe(ch: Channel<String>) {
        subscribers.remove(ch)
        ch.close()
    }
}
