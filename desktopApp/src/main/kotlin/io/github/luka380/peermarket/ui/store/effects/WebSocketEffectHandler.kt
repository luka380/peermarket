package io.github.luka380.peermarket.ui.store.effects

import io.ktor.client.HttpClient
import io.ktor.client.engine.cio.CIO
import io.ktor.client.plugins.websocket.DefaultClientWebSocketSession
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
import kotlinx.coroutines.channels.consumeEach
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.Json
import io.github.luka380.peermarket.shared.id.NodeId
import io.github.luka380.peermarket.shared.id.UuidV7
import io.github.luka380.peermarket.shared.proto.ControlFrameType
import io.github.luka380.peermarket.shared.proto.ControlPeerView
import io.github.luka380.peermarket.shared.proto.Envelope
import io.github.luka380.peermarket.shared.proto.EnvelopeJson
import io.github.luka380.peermarket.shared.proto.EventBody
import io.github.luka380.peermarket.shared.proto.SettingsSnapshotBody
import io.github.luka380.peermarket.shared.proto.SnapshotBody
import io.github.luka380.peermarket.ui.discovery.HarnessClient
import io.github.luka380.peermarket.ui.store.Action
import io.github.luka380.peermarket.ui.store.DiscoveredPeer
import io.github.luka380.peermarket.ui.store.Health
import io.github.luka380.peermarket.ui.store.LinkView
import io.github.luka380.peermarket.ui.store.NodeView
import io.github.luka380.peermarket.ui.store.SideEffect
import io.github.luka380.peermarket.ui.store.Store

class WebSocketEffectHandler(
    private val store: Store,
    private val scope: CoroutineScope =
        CoroutineScope(Dispatchers.IO + SupervisorJob()),
    private val harness: HarnessClient = HarnessClient(),
) {
    private val http = HttpClient(CIO) { install(WebSockets) }
    private val lock = Mutex()
    private var session: DefaultClientWebSocketSession? = null
    private var pump: Job? = null

    init {
        store.registerEffectHandler { effect ->
            scope.launch { handle(effect) }
        }
    }

    private suspend fun handle(effect: SideEffect) {
        when (effect) {
            is SideEffect.OpenWebSocket -> open(effect.host, effect.port)
            SideEffect.CloseWebSocket -> closeQuietly()
            is SideEffect.SendControlFrame -> send(effect.typeTag, effect.jsonBody)
            is SideEffect.SendOneShotControlFrame ->
                sendOneShot(effect.host, effect.port, effect.typeTag, effect.jsonBody)
            is SideEffect.KillRemote -> send("KILL", "{}")
            is SideEffect.EmitEvent -> { /* handled inside Store */ }
        }
    }

    private suspend fun sendOneShot(host: String, port: Int, typeTag: String, jsonBody: String) {
        runCatching {
            // Same routing as open(): everything via the harness.
            val ws = http.webSocketSession(
                method = io.ktor.http.HttpMethod.Get,
                host = harness.gatewayHost, port = harness.gatewayPort,
                path = harness.controlPath(host, port),
            )
            val env = Envelope(
                type = typeTag,
                msgId = UuidV7.newString(),
                from = "gui", to = "node",
                lamport = 0, epoch = 0, ttl = 1,
                body = Json.parseToJsonElement(jsonBody.ifEmpty { "{}" }),
            )
            ws.send(Frame.Text(EnvelopeJson.encode(env)))
            // Give the server a moment to process before closing.
            kotlinx.coroutines.delay(150)
            runCatching { ws.close() }
        }.onFailure {
            store.submit(Action.WebSocketError("one-shot to $host:$port failed: ${it.message}"))
        }
    }

    private suspend fun open(host: String, port: Int) {
        closeQuietly()
        try {
            // All cluster traffic flows through the harness on the docker
            // bridge — the GUI keeps just one socket out to the gateway.
            val s = http.webSocketSession(
                method = HttpMethod.Get,
                host = harness.gatewayHost, port = harness.gatewayPort,
                path = harness.controlPath(host, port),
            )
            lock.withLock { session = s }
            pump = scope.launch {
                try {
                    s.incoming.consumeEach { frame ->
                        if (frame is Frame.Text) onFrame(EnvelopeJson.decode(frame.readText()))
                    }
                } catch (t: Throwable) {
                    store.submit(Action.WebSocketError(t.message ?: "session error"))
                } finally {
                    lock.withLock { if (session === s) session = null }
                    store.submit(Action.DetachedFromNode)
                }
            }
        } catch (t: Throwable) {
            store.submit(Action.WebSocketError("connect failed: ${t.message}"))
        }
    }

    private suspend fun closeQuietly() {
        pump?.cancel(); pump = null
        val s = lock.withLock { val v = session; session = null; v }
        s?.let { runCatching { it.close() } }
    }

    private suspend fun send(typeTag: String, jsonBody: String) {
        val s = lock.withLock { session } ?: return
        val env = Envelope(
            type = typeTag,
            msgId = UuidV7.newString(),
            from = "gui", to = "node",
            lamport = 0, epoch = 0, ttl = 1,
            body = Json.parseToJsonElement(jsonBody.ifEmpty { "{}" }),
        )
        runCatching { s.send(Frame.Text(EnvelopeJson.encode(env))) }
    }

    private fun onFrame(env: Envelope) {
        when (env.type) {
            ControlFrameType.SNAPSHOT -> {
                val body = Json.decodeFromJsonElement(SnapshotBody.serializer(), env.body)
                val attachedHost = body.selfControlHost.ifBlank { body.selfHost }
                val attachedPort = if (body.selfControlPort > 0) body.selfControlPort else body.selfPort
                store.submit(Action.AttachedToNode(NodeId(body.selfNodeId), attachedHost, attachedPort))
                val nodes = (listOf(viewSelf(body)) + body.neighbors.map { viewPeer(it) })
                    .associateBy { it.id }
                val links = body.neighbors.map {
                    LinkView(
                        a = NodeId(body.selfNodeId),
                        b = NodeId(it.nodeId),
                        rttMs = it.rttMs,
                        simulatedMs = it.simulatedMs,
                    )
                }
                store.submit(Action.SnapshotReceived(nodes, links))
                // Peer expansion: the attached node hands us its full neighbor list
                // (with their /control endpoints). This is the P2P replacement for
                // asking a (now-defunct) bootstrap server.
                val peersFromSnapshot = buildList {
                    val selfControlHost = body.selfControlHost.ifBlank { body.selfHost }
                    add(
                        DiscoveredPeer(
                            nodeId = body.selfNodeId,
                            host = selfControlHost,
                            listenPort = body.selfPort,
                            controlPort = body.selfControlPort,
                        ),
                    )
                    for (p in body.neighbors) {
                        if (p.controlPort > 0) {
                            add(
                                DiscoveredPeer(
                                    nodeId = p.nodeId,
                                    host = p.controlHost.ifBlank { p.host },
                                    listenPort = p.port,
                                    controlPort = p.controlPort,
                                ),
                            )
                        }
                    }
                }
                if (peersFromSnapshot.isNotEmpty()) {
                    store.submit(Action.SnapshotPeerExpansion(peersFromSnapshot))
                }
            }
            ControlFrameType.EVENT -> {
                val body = Json.decodeFromJsonElement(EventBody.serializer(), env.body)
                store.submit(Action.LogLineReceived(body.line))
            }
            ControlFrameType.SETTINGS_SNAPSHOT -> {
                val body = Json.decodeFromJsonElement(SettingsSnapshotBody.serializer(), env.body)
                store.submit(Action.SettingsReceived(body.settings))
            }
        }
    }

    private fun viewSelf(b: SnapshotBody): NodeView = NodeView(
        id = NodeId(b.selfNodeId),
        host = b.selfHost,
        port = b.selfPort,
        health = Health.LIVE,
        shards = emptyList(),
        lamport = 0,
    )

    private fun viewPeer(p: ControlPeerView): NodeView = NodeView(
        id = NodeId(p.nodeId),
        host = p.host, port = p.port,
        health = Health.LIVE,
        shards = emptyList(),
        lamport = 0,
    )
}
