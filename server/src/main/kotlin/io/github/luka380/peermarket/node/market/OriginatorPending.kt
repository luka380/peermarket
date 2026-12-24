package io.github.luka380.peermarket.node.market

import kotlinx.coroutines.CompletableDeferred
import java.util.concurrent.ConcurrentHashMap

class OriginatorPending<R> {

    private val map = ConcurrentHashMap<String, CompletableDeferred<R>>()

    fun register(msgId: String): CompletableDeferred<R> {
        val d = CompletableDeferred<R>()
        map[msgId] = d
        return d
    }

    fun complete(msgId: String, value: R): Boolean {
        val d = map.remove(msgId) ?: return false
        return d.complete(value)
    }

    fun cancel(msgId: String) { map.remove(msgId)?.cancel() }
}
