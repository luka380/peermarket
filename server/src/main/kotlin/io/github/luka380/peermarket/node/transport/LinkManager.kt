package io.github.luka380.peermarket.node.transport

import io.ktor.client.plugins.websocket.DefaultClientWebSocketSession
import io.ktor.websocket.close
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import io.github.luka380.peermarket.shared.proto.Envelope

data class PeerAddress(val nodeId: String, val host: String, val port: Int) {
    val key: String get() = "$host:$port"
}

class LinkManager(
    private val client: PeerClient,
    private val shaper: LatencyShaper,
    private val onInbound: suspend (Envelope) -> Unit,
    private val scope: CoroutineScope =
        CoroutineScope(Dispatchers.IO + SupervisorJob()),
) {
    private val sessions = mutableMapOf<String, DefaultClientWebSocketSession>()
    private val lock = Mutex()

    suspend fun connect(peer: PeerAddress) {
        lock.withLock {
            if (sessions.containsKey(peer.key)) return@withLock
            val s = client.open(peer.host, peer.port)
            sessions[peer.key] = s
            scope.launch {
                try { client.pump(s) { onInbound(it) } }
                finally { lock.withLock { sessions.remove(peer.key) } }
            }
        }
    }

    suspend fun send(peer: PeerAddress, env: Envelope) {
        var s = lock.withLock { sessions[peer.key] }
        if (s == null) {
            runCatching { connect(peer) }
            s = lock.withLock { sessions[peer.key] } ?: return
        }
        shaper.delayFor(peer.key)
        runCatching { client.send(s, env) }
    }

    suspend fun close(peer: PeerAddress) {
        lock.withLock {
            val s = sessions.remove(peer.key)
            if (s != null) s.close()
        }
    }

    suspend fun closeAll() {
        lock.withLock {
            for (s in sessions.values) s.close()
            sessions.clear()
        }
    }

    fun connectedKeys(): Set<String> = synchronized(this) { sessions.keys.toSet() }
}
