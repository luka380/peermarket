package org.example.peermarket.node.control

import io.ktor.serialization.kotlinx.json.json
import io.ktor.server.application.install
import io.ktor.server.engine.EmbeddedServer
import io.ktor.server.engine.embeddedServer
import io.ktor.server.netty.Netty
import io.ktor.server.plugins.contentnegotiation.ContentNegotiation
import io.ktor.server.routing.routing
import io.ktor.server.websocket.WebSockets
import io.ktor.server.websocket.pingPeriod
import io.ktor.server.websocket.timeout
import io.ktor.server.websocket.webSocket
import io.ktor.websocket.Frame
import io.ktor.websocket.readText
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.consumeEach
import kotlinx.coroutines.launch
import kotlinx.serialization.json.Json
import org.example.peermarket.node.log.MarketLogger
import org.example.peermarket.node.market.CommandQueue
import org.example.peermarket.node.market.CommandService
import org.example.peermarket.node.settings.SettingsRegistry
import org.example.peermarket.node.shard.ItemStore
import org.example.peermarket.node.topology.FingerTable
import org.example.peermarket.node.transport.LatencyShaper
import org.example.peermarket.shared.id.ItemId
import org.example.peermarket.shared.id.NodeId
import org.example.peermarket.shared.id.UuidV7
import org.example.peermarket.shared.proto.CmdBuyBody
import org.example.peermarket.shared.proto.CmdListItemBody
import org.example.peermarket.shared.proto.CmdSearchBody
import org.example.peermarket.shared.proto.CmdSubscribeBody
import org.example.peermarket.shared.proto.ControlFrameType
import org.example.peermarket.shared.proto.ControlPeerView
import org.example.peermarket.shared.proto.Envelope
import org.example.peermarket.shared.proto.EnvelopeJson
import org.example.peermarket.shared.proto.EventBody
import org.example.peermarket.shared.proto.SetSettingBody
import org.example.peermarket.shared.proto.SetSimulatedLatencyBody
import org.example.peermarket.shared.proto.SettingsSnapshotBody
import org.example.peermarket.shared.proto.SnapshotBody
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.time.Duration.Companion.seconds

class ControlServer(
    private val listenPort: Int,
    private val service: CommandService,
    private val finger: FingerTable,
    private val store: ItemStore,
    private val shaper: LatencyShaper,
    private val queue: CommandQueue,
    private val settings: SettingsRegistry,
    private val onKill: suspend () -> Nothing,
    /** Control port that external clients reach — may differ from [listenPort] under Docker port mapping. */
    private val advertisedControlPort: Int = listenPort,
    /** GUI-routable host published in snapshots. Defaults to the CommandService's selfHost. */
    private val advertisedControlHost: String = service.selfHost,
) {
    private var engine: EmbeddedServer<*, *>? = null
    private val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())

    /** Per-session pushers; a registry onChange fans SETTINGS_SNAPSHOT to each. */
    private val settingsPushers = CopyOnWriteArrayList<suspend () -> Unit>()

    /** Unsubscribe handle returned by [SettingsRegistry.onChange]; cleared in [stop]. */
    private var settingsSub: (() -> Unit)? = null

    fun start() {
        settingsSub = settings.onChange {
            settingsPushers.forEach { push -> scope.launch { runCatching { push() } } }
        }
        engine = embeddedServer(Netty, port = listenPort, host = "0.0.0.0") {
            install(WebSockets) {
                pingPeriod = 15.seconds
                timeout = 60.seconds
            }
            install(ContentNegotiation) { json() }
            routing {
                webSocket("/control") {
                    // 1. Push the initial snapshot + settings snapshot.
                    send(Frame.Text(EnvelopeJson.encode(buildSnapshot())))
                    send(Frame.Text(EnvelopeJson.encode(buildSettingsSnapshot())))
                    // 1b. Register a per-session settings pusher.
                    val pusher: suspend () -> Unit = {
                        send(Frame.Text(EnvelopeJson.encode(buildSettingsSnapshot())))
                    }
                    settingsPushers += pusher
                    // 2. Subscribe to the log sink and pump events.
                    val ch = ControlSink.subscribe()
                    val pumpJob = scope.launch {
                        ch.consumeEach { line ->
                            try {
                                send(Frame.Text(EnvelopeJson.encode(buildEvent(line))))
                            } catch (_: Throwable) { /* session closed */ }
                        }
                    }
                    // 3. Read inbound frames until the session closes.
                    try {
                        incoming.consumeEach { frame ->
                            if (frame is Frame.Text) handle(EnvelopeJson.decode(frame.readText())) { env ->
                                send(Frame.Text(EnvelopeJson.encode(env)))
                            }
                        }
                    } finally {
                        settingsPushers.remove(pusher)
                        pumpJob.cancel()
                        ControlSink.unsubscribe(ch)
                    }
                }
            }
        }.also { it.start(wait = false) }
    }

    fun stop() {
        settingsSub?.invoke()
        settingsSub = null
        engine?.stop(gracePeriodMillis = 200, timeoutMillis = 1_000)
        engine = null
    }

    private fun buildSnapshot(): Envelope {
        val neighbors = finger.neighbors().map {
            ControlPeerView(
                nodeId = it.nodeId.value, host = it.host, port = it.port,
                ringKey = it.ringKey, rttMs = 0,
                simulatedMs = shaper.baseLatencyMs("${it.host}:${it.port}"),
                controlPort = it.controlPort,
                controlHost = it.controlHost,
            )
        }
        val body = SnapshotBody(
            selfNodeId = service.selfId.value,
            selfHost = service.selfHost,
            selfPort = service.selfPort,
            selfControlPort = advertisedControlPort,
            selfControlHost = advertisedControlHost,
            neighbors = neighbors,
            items = store.snapshot().size,
        )
        return Envelope(
            type = ControlFrameType.SNAPSHOT,
            msgId = UuidV7.newString(),
            from = service.selfId.value, to = "gui",
            lamport = 0, epoch = 0, ttl = 1,
            body = Json.encodeToJsonElement(SnapshotBody.serializer(), body),
        )
    }

    private fun buildEvent(line: String): Envelope = Envelope(
        type = ControlFrameType.EVENT,
        msgId = UuidV7.newString(),
        from = service.selfId.value, to = "gui",
        lamport = 0, epoch = 0, ttl = 1,
        body = Json.encodeToJsonElement(EventBody.serializer(), EventBody(line)),
    )

    private suspend fun handle(env: Envelope, reply: suspend (Envelope) -> Unit) {
        when (env.type) {
            ControlFrameType.CMD_LIST_ITEM -> {
                val b = Json.decodeFromJsonElement(CmdListItemBody.serializer(), env.body)
                queue.submit { service.listItem(b.name, b.qty) }
            }
            ControlFrameType.CMD_SEARCH -> {
                val b = Json.decodeFromJsonElement(CmdSearchBody.serializer(), env.body)
                queue.submit { service.search(b.name) }
            }
            ControlFrameType.CMD_SUBSCRIBE -> {
                val b = Json.decodeFromJsonElement(CmdSubscribeBody.serializer(), env.body)
                queue.submit { service.subscribe(NodeId("${b.host}:${b.port}")) }
            }
            ControlFrameType.CMD_BUY -> {
                val b = Json.decodeFromJsonElement(CmdBuyBody.serializer(), env.body)
                queue.submit { service.buy(ItemId(b.itemId), b.qty) }
            }
            ControlFrameType.CMD_STOP, ControlFrameType.KILL -> {
                MarketLogger.boot("control: shutdown requested")
                onKill()
            }
            // Observer-only control; shaper.override is concurrent-safe (ConcurrentHashMap)
            // and intentionally bypasses the command queue so latency tuning isn't
            // serialized behind market commands.
            ControlFrameType.SET_SIMULATED_LATENCY -> {
                val b = Json.decodeFromJsonElement(SetSimulatedLatencyBody.serializer(), env.body)
                shaper.override(b.peerKey, b.latencyMs)
            }
            ControlFrameType.SET_SETTING -> {
                val b = Json.decodeFromJsonElement(SetSettingBody.serializer(), env.body)
                queue.submit { settings.set(b.key, b.value) }
            }
            ControlFrameType.GET_SETTINGS -> {
                reply(buildSettingsSnapshot())
            }
            ControlFrameType.ATTACH -> {
                // Already pushed a snapshot at open; nothing to do.
            }
        }
    }

    private fun buildSettingsSnapshot(): Envelope = Envelope(
        type = ControlFrameType.SETTINGS_SNAPSHOT,
        msgId = UuidV7.newString(),
        from = service.selfId.value, to = "gui",
        lamport = 0, epoch = 0, ttl = 1,
        body = Json.encodeToJsonElement(
            SettingsSnapshotBody.serializer(), SettingsSnapshotBody(settings.snapshot()),
        ),
    )
}
