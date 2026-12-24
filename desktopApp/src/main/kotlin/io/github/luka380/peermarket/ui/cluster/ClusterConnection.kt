package io.github.luka380.peermarket.ui.cluster

import io.github.luka380.peermarket.shared.NodeId
import io.github.luka380.peermarket.shared.control.ControlAddress
import io.github.luka380.peermarket.shared.control.ControlClient
import io.github.luka380.peermarket.shared.protocol.Done
import io.github.luka380.peermarket.shared.protocol.GatewayPeers
import io.github.luka380.peermarket.shared.protocol.LogLine
import io.github.luka380.peermarket.shared.protocol.NodeStatus
import io.github.luka380.peermarket.ui.store.Action
import io.github.luka380.peermarket.ui.store.SideEffect
import io.ktor.client.request.get
import io.ktor.client.statement.bodyAsText
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import java.io.Closeable
import java.io.IOException

/** Carries out what the store asks for: watches all nodes, and keeps a control connection to one of them. */
class ClusterConnection(private val scope: CoroutineScope, private val submit: (Action) -> Unit) : Closeable {
    private val client = ControlClient()
    private var watching: Job? = null
    private var control: Job? = null
    private var requests = Channel<SideEffect.Send>()

    @Volatile
    private var addresses: Map<NodeId, ControlAddress> = emptyMap()

    @Synchronized
    fun perform(effect: SideEffect) {
        when (effect) {
            is SideEffect.Watch -> watching = scope.launch { watch(effect.entrance) }

            SideEffect.StopWatching -> {
                watching?.cancel()
                control?.cancel()
            }

            is SideEffect.OpenControl -> {
                control?.cancel()
                val fresh = Channel<SideEffect.Send>(Channel.UNLIMITED)
                requests = fresh
                control = scope.launch { control(effect.node, fresh) }
            }

            is SideEffect.Send -> requests.trySend(effect)
            is SideEffect.Notify -> Unit
        }
    }

    private suspend fun watch(entrance: Entrance) {
        var failures = 0
        while (true) {
            val nodes =
                try {
                    find(entrance)
                } catch (_: Exception) {
                    currentCoroutineContext().ensureActive()
                    emptyMap()
                }
            // A single empty answer can be an accident. The connection is given up after several.
            if (nodes.isEmpty() && (addresses.isEmpty() || ++failures == MAX_FAILURES)) {
                addresses = emptyMap()
                submit(Action.ConnectFailed("No node answers at ${entrance.host}:${entrance.port}"))
                return
            }
            if (nodes.isNotEmpty()) {
                failures = 0
                addresses = nodes.mapValues { entrance.addressOf(it.value.self) }
                submit(Action.NodesSeen(nodes))
            }
            delay(WATCH_PAUSE_MS)
        }
    }

    private suspend fun find(entrance: Entrance): Map<NodeId, NodeStatus> =
        when (entrance) {
            is Entrance.Node -> client.explore(listOf(ControlAddress(entrance.host, entrance.port)) + addresses.values)

            is Entrance.Gateway -> {
                val text = client.http.get("http://${entrance.host}:${entrance.port}/peers").bodyAsText()
                val peers =
                    try {
                        Json.decodeFromString<GatewayPeers>(text).peers
                    } catch (_: SerializationException) {
                        emptyList()
                    }
                coroutineScope { peers.map { async { client.status(entrance.addressOf(it)) } }.awaitAll() }
                    .filterNotNull().associateBy { it.self.id }
            }
        }

    private suspend fun control(node: NodeId, requests: Channel<SideEffect.Send>) {
        try {
            client.open(addresses[node] ?: return, history = true) {
                coroutineScope {
                    val sending = launch { for (effect in requests) send(effect.request) }
                    while (true) {
                        when (val event = next() ?: break) {
                            is LogLine -> submit(Action.LineReceived(node, event.text))
                            is NodeStatus -> submit(Action.StatusReceived(event))
                            is Done -> submit(Action.CommandDone(event.id, event.error))
                        }
                    }
                    sending.cancel()
                }
            }
        } catch (_: IOException) {
            // Reported below, like an orderly end.
        }
        submit(Action.NodeLost(node))
    }

    override fun close() = client.close()

    private companion object {
        const val WATCH_PAUSE_MS = 1_500L
        const val MAX_FAILURES = 4
    }
}
