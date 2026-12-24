package io.github.luka380.peermarket.ui.cluster

import io.github.luka380.peermarket.shared.NodeId
import io.github.luka380.peermarket.shared.control.ControlAddress
import io.github.luka380.peermarket.shared.control.ControlClient
import io.github.luka380.peermarket.shared.protocol.Alive
import io.github.luka380.peermarket.shared.protocol.Done
import io.github.luka380.peermarket.shared.protocol.GatewayPeers
import io.github.luka380.peermarket.shared.protocol.LogLine
import io.github.luka380.peermarket.shared.protocol.NodeStatus
import io.github.luka380.peermarket.shared.protocol.Started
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
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import java.io.Closeable
import java.io.IOException

/** Carries out what the store asks for: watches all nodes, and keeps a control connection to one of them. */
class ClusterConnection(private val scope: CoroutineScope, private val submit: (Action) -> Unit) : Closeable {
    private val client = ControlClient()
    private var watching: Watching? = null
    private var control: Job? = null
    private var requests = Channel<SideEffect.Send>()

    /** One connection to a cluster. What it has found out ends with it. */
    private inner class Watching(private val entrance: Entrance) {
        @Volatile
        var addresses: Map<NodeId, ControlAddress> = emptyMap()
            private set
        private val job = scope.launch { run() }

        fun cancel() = job.cancel()

        private suspend fun run() {
            var failures = 0
            while (true) {
                val nodes =
                    try {
                        find()
                    } catch (_: Exception) {
                        currentCoroutineContext().ensureActive()
                        emptyMap()
                    }
                // A single empty answer can be an accident. The connection is given up after several.
                if (nodes.isEmpty() && (addresses.isEmpty() || ++failures == MAX_FAILURES)) {
                    submit(Action.ConnectFailed(entrance, "No node answers at ${entrance.host}:${entrance.port}"))
                    return
                }
                if (nodes.isNotEmpty()) {
                    failures = 0
                    currentCoroutineContext().ensureActive()
                    addresses = nodes.mapValues { entrance.addressOf(it.value.self) }
                    submit(Action.NodesSeen(entrance, nodes))
                }
                delay(WATCH_PAUSE_MS)
            }
        }

        private suspend fun find(): Map<NodeId, NodeStatus> =
            when (entrance) {
                is Entrance.Node -> client.explore(
                    listOf(ControlAddress(entrance.host, entrance.port)) + addresses.values,
                )

                is Entrance.Gateway -> {
                    val text =
                        withTimeout(ANSWER_LIMIT_MS) {
                            client.http.get("http://${entrance.host}:${entrance.port}/peers").bodyAsText()
                        }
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
    }

    @Synchronized
    fun perform(effect: SideEffect) {
        when (effect) {
            is SideEffect.Watch -> watching = Watching(effect.entrance)

            SideEffect.StopWatching -> {
                watching?.cancel()
                watching = null
                control?.cancel()
            }

            is SideEffect.OpenControl -> {
                control?.cancel()
                val fresh = Channel<SideEffect.Send>(Channel.UNLIMITED)
                requests = fresh
                val address = watching?.addresses?.get(effect.node)
                control = scope.launch { control(effect.node, address, fresh) }
            }

            is SideEffect.Send -> requests.trySend(effect)
            is SideEffect.Notify -> Unit
        }
    }

    private suspend fun control(node: NodeId, address: ControlAddress?, requests: Channel<SideEffect.Send>) {
        try {
            client.open(address ?: throw IOException("no address"), history = true) {
                coroutineScope {
                    val sending = launch { for (effect in requests) send(effect.request) }
                    while (true) {
                        when (val event = next() ?: break) {
                            is LogLine -> submit(Action.LineReceived(node, event.text))
                            is NodeStatus -> submit(Action.StatusReceived(event))
                            is Started -> submit(Action.CommandStarted(event.id))
                            is Done -> submit(Action.CommandDone(event.id, event.error))
                            Alive -> Unit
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
        const val ANSWER_LIMIT_MS = 5_000L
        const val MAX_FAILURES = 4
    }
}
