package io.github.luka380.peermarket.ui.discovery

import io.ktor.client.HttpClient
import io.ktor.client.engine.cio.CIO
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.plugins.websocket.WebSockets
import io.ktor.client.plugins.websocket.webSocketSession
import io.ktor.http.HttpMethod
import io.ktor.websocket.Frame
import io.ktor.websocket.close
import io.ktor.websocket.readText
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import io.github.luka380.peermarket.shared.id.NodeId
import io.github.luka380.peermarket.shared.proto.ControlFrameType
import io.github.luka380.peermarket.shared.proto.EnvelopeJson
import io.github.luka380.peermarket.shared.proto.SnapshotBody
import io.github.luka380.peermarket.ui.store.Action
import io.github.luka380.peermarket.ui.store.DiscoveredPeer
import io.github.luka380.peermarket.ui.store.Health
import io.github.luka380.peermarket.ui.store.LinkView
import io.github.luka380.peermarket.ui.store.NodeView
import io.github.luka380.peermarket.ui.store.Store

/**
 * Periodically polls every discovered peer's /control snapshot and produces the
 * GLOBAL graph: every node it can reach (via transitive snapshot expansion),
 * with all undirected edges that any one peer reported. Without this engine
 * the graph shows only the attached node's spokes — a star.
 *
 * Each probe is a short-lived WS: open → read one SNAPSHOT → close.
 *
 * Discovery growth: when a probed peer reports a neighbor with a controlHost +
 * controlPort we haven't seen yet, we add it to the discovery list. Next tick
 * probes the new addresses too. Steady state: every node in the cluster.
 */
class MeshExpansionEngine(
    private val store: Store,
    private val refreshMs: Long = 8_000L,
    private val harness: HarnessClient = HarnessClient(),
) {
    private val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())
    private var job: Job? = null
    private val http = HttpClient(CIO) {
        install(WebSockets)
        install(HttpTimeout) {
            connectTimeoutMillis = 800
            requestTimeoutMillis = 1800
        }
    }

    fun start() {
        if (job != null) return
        System.err.println("[mesh-expansion] starting; refresh ${refreshMs}ms")
        job = scope.launch {
            while (isActive) {
                val peers = store.state.value.discovered.filter { it.controlPort > 0 }
                if (peers.isEmpty()) { delay(refreshMs); continue }

                // Directed edges: (source_nodeId, target_nodeId) → simulatedMs.
                // Finger tables are directional and capped at MAX_NEIGHBORS, so this
                // representation makes the cap visible: every source has ≤ N out-edges.
                val edges = HashMap<Pair<String, String>, Int>()
                val nodeViews = HashMap<NodeId, NodeView>()
                val expanded = LinkedHashMap<String, DiscoveredPeer>()

                fun addPeer(p: DiscoveredPeer) {
                    val key = "${p.host}:${if (p.controlPort > 0) p.controlPort else p.listenPort}"
                    val existing = expanded[key]
                    if (existing == null || (existing.controlPort == 0 && p.controlPort > 0)) {
                        expanded[key] = p
                    }
                }

                for (peer in peers) {
                    val snap = fetch(peer.host, peer.controlPort) ?: continue
                    val selfId = snap.selfNodeId
                    val selfCtlHost = snap.selfControlHost.ifBlank { snap.selfHost }
                    nodeViews[NodeId(selfId)] = NodeView(
                        id = NodeId(selfId),
                        host = snap.selfHost,
                        port = snap.selfPort,
                        health = Health.LIVE,
                        shards = emptyList(),
                        lamport = 0,
                    )
                    addPeer(
                        DiscoveredPeer(
                            nodeId = selfId,
                            host = selfCtlHost,
                            listenPort = snap.selfPort,
                            controlPort = snap.selfControlPort,
                        ),
                    )
                    for (n in snap.neighbors) {
                        // DIRECTED edge: `selfId` has `n.nodeId` in its finger table.
                        edges[selfId to n.nodeId] = n.simulatedMs
                        nodeViews[NodeId(n.nodeId)] = NodeView(
                            id = NodeId(n.nodeId),
                            host = n.host, port = n.port,
                            health = Health.LIVE,
                            shards = emptyList(),
                            lamport = 0,
                        )
                        if (n.controlPort > 0) {
                            addPeer(
                                DiscoveredPeer(
                                    nodeId = n.nodeId,
                                    host = n.controlHost.ifBlank { n.host },
                                    listenPort = n.port,
                                    controlPort = n.controlPort,
                                ),
                            )
                        }
                    }
                }

                val linkList = edges.map { (pair, ms) ->
                    // a = source (finger holder), b = target (pointed at).
                    LinkView(NodeId(pair.first), NodeId(pair.second), rttMs = 0, simulatedMs = ms)
                }
                if (nodeViews.isNotEmpty()) {
                    store.submit(Action.MeshExpansionResult(nodeViews, linkList, expanded.values.toList()))
                }
                System.err.println(
                    "[mesh-expansion] probed ${peers.size} peers → ${nodeViews.size} nodes, ${linkList.size} directed fingers, ${expanded.size} discovered",
                )
                delay(refreshMs)
            }
        }
    }

    fun stop() {
        job?.cancel(); job = null
        runCatching { http.close() }
        scope.cancel()
    }

    private suspend fun fetch(host: String, port: Int): SnapshotBody? {
        return withTimeoutOrNull(1800) {
            runCatching {
                val ws = http.webSocketSession(
                    method = HttpMethod.Get,
                    host = harness.gatewayHost, port = harness.gatewayPort,
                    path = harness.controlPath(host, port),
                )
                val frame = ws.incoming.receive()
                runCatching { ws.close() }
                if (frame is Frame.Text) {
                    val env = EnvelopeJson.decode(frame.readText())
                    if (env.type == ControlFrameType.SNAPSHOT) {
                        return@withTimeoutOrNull Json.decodeFromJsonElement(
                            SnapshotBody.serializer(), env.body,
                        )
                    }
                }
                null
            }.getOrNull()
        }
    }

    private fun orderPair(a: String, b: String): Pair<String, String> =
        if (a <= b) a to b else b to a
}
