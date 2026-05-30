package org.example.peermarket.node.market

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch
import org.example.peermarket.node.log.MarketLogger

/**
 * Single serial command intake shared by stdin (console / file redirect) and
 * the /control WebSocket. One consumer coroutine runs each submitted unit to
 * completion in FIFO order, so command *execution* is mutually exclusive across
 * sources. The ws event stream is independent of this queue.
 */
class CommandQueue(scope: CoroutineScope) {
    private val ch = Channel<suspend () -> Unit>(Channel.UNLIMITED)

    init {
        scope.launch {
            for (unit in ch) {
                runCatching { unit() }
                    .onFailure { MarketLogger.boot("command failed: ${it.message}") }
            }
        }
    }

    fun submit(block: suspend () -> Unit) { ch.trySend(block) }
}
