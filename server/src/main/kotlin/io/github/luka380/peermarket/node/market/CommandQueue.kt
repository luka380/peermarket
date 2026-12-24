package io.github.luka380.peermarket.node.market

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch
import io.github.luka380.peermarket.node.log.MarketLogger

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
            for (cmd in ch) {
                runCatching { cmd() }
                    .onFailure { MarketLogger.boot("command failed: ${it.message}") }
            }
        }
    }

    /** Returns false if the queue is already closed (scope cancelled / shutting down). */
    fun submit(block: suspend () -> Unit): Boolean = ch.trySend(block).isSuccess
}
