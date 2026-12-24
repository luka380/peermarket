package io.github.luka380.peermarket.ui.discovery

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import io.github.luka380.peermarket.ui.store.Action
import io.github.luka380.peermarket.ui.store.DiscoveredPeer
import io.github.luka380.peermarket.ui.store.Store
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.URL

@Serializable
private data class HarnessPeer(
    val nodeId: String, val host: String, val port: Int, val controlPort: Int = 0,
)

/**
 * Polls the harness's /peers endpoint and feeds the result into the store as
 * a `DiscoveryListUpdated` action. The peer entries carry docker-internal
 * host:port pairs — the WS layer routes them through the harness tunnel.
 */
class HarnessDiscoveryEngine(
    private val store: Store,
    private val harness: HarnessClient = HarnessClient(),
    private val refreshMs: Long = 2_000L,
) {
    private val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())
    private var job: Job? = null

    fun start() {
        if (job != null) return
        System.err.println("[harness] polling ${harness.peersUrl()} every ${refreshMs}ms")
        job = scope.launch {
            while (isActive) {
                val peers = runCatching { fetch() }.getOrDefault(emptyList())
                store.submit(
                    Action.DiscoveryListUpdated(
                        peers.map {
                            DiscoveredPeer(
                                nodeId = it.nodeId,
                                host = it.host,
                                listenPort = it.port,
                                controlPort = it.controlPort,
                            )
                        },
                    ),
                )
                delay(refreshMs)
            }
        }
    }

    fun stop() { job?.cancel(); job = null; scope.cancel() }

    private fun fetch(): List<HarnessPeer> {
        val conn = URL(harness.peersUrl()).openConnection() as HttpURLConnection
        conn.connectTimeout = 800
        conn.readTimeout = 1500
        return try {
            if (conn.responseCode != 200) return emptyList()
            val text = BufferedReader(InputStreamReader(conn.inputStream, Charsets.UTF_8)).use { it.readText() }
            Json.decodeFromString(ListSerializer(HarnessPeer.serializer()), text)
        } finally {
            conn.disconnect()
        }
    }
}
