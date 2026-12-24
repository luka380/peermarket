package io.github.luka380.peermarket.ui.store

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * Pure: (state, intent|action) → (state, side effects).
 * Real reducers live in this single file because the surface is small;
 * once it grows, split per feature (attach/, market/, graph/, …).
 */
object Reducer {

    fun applyIntent(state: State, intent: Intent): Pair<State, List<SideEffect>> = when (intent) {
        is Intent.AttachTo -> state.copy(
            attachedHost = intent.host,
            attachedPort = intent.port,
        ) to listOf(SideEffect.OpenWebSocket(intent.host, intent.port))

        Intent.Detach -> state.copy(attachedNode = null) to listOf(SideEffect.CloseWebSocket)

        is Intent.FireListItem -> state to listOf(
            SideEffect.SendControlFrame(
                typeTag = "CMD_LIST_ITEM",
                jsonBody = Json.encodeToString(
                    kotlinx.serialization.json.JsonObject.serializer(),
                    buildJsonObject {
                        put("name", intent.name)
                        put("qty", intent.qty)
                    },
                ),
            )
        )

        is Intent.FireSearch -> state to listOf(
            SideEffect.SendControlFrame(
                "CMD_SEARCH",
                Json.encodeToString(
                    kotlinx.serialization.json.JsonObject.serializer(),
                    buildJsonObject { put("name", intent.name) },
                ),
            )
        )

        is Intent.FireSubscribe -> state to listOf(
            SideEffect.SendControlFrame(
                "CMD_SUBSCRIBE",
                Json.encodeToString(
                    kotlinx.serialization.json.JsonObject.serializer(),
                    buildJsonObject {
                        put("host", intent.host)
                        put("port", intent.port)
                    },
                ),
            )
        )

        is Intent.FireBuy -> state to listOf(
            SideEffect.SendControlFrame(
                "CMD_BUY",
                Json.encodeToString(
                    kotlinx.serialization.json.JsonObject.serializer(),
                    buildJsonObject {
                        put("item_id", intent.itemId)
                        put("qty", intent.qty)
                    },
                ),
            )
        )

        is Intent.AdjustLatency -> state to listOf(
            SideEffect.SendControlFrame(
                "SET_SIMULATED_LATENCY",
                Json.encodeToString(
                    kotlinx.serialization.json.JsonObject.serializer(),
                    buildJsonObject {
                        // Wire format matches SetSimulatedLatencyBody on the server.
                        put("peerKey", intent.peer.value)
                        put("latencyMs", intent.ms)
                    },
                ),
            )
        )

        is Intent.SetEdgeLatency -> state to listOf(
            SideEffect.SendOneShotControlFrame(
                host = intent.sourceHost,
                port = intent.sourceControlPort,
                typeTag = "SET_SIMULATED_LATENCY",
                jsonBody = Json.encodeToString(
                    kotlinx.serialization.json.JsonObject.serializer(),
                    buildJsonObject {
                        put("peerKey", intent.targetPeerKey)
                        put("latencyMs", intent.ms)
                    },
                ),
            ),
        )

        is Intent.KillNode -> state to listOf(
            SideEffect.KillRemote(intent.target),
            SideEffect.EmitEvent(Event.NodeKilledByUs),
        )

        is Intent.SetField -> state.copy(pendingForms = intent.update(state.pendingForms)) to emptyList()

        Intent.RequestSettings -> state to listOf(
            SideEffect.SendControlFrame(
                "GET_SETTINGS",
                Json.encodeToString(
                    kotlinx.serialization.json.JsonObject.serializer(),
                    buildJsonObject { },
                ),
            )
        )

        is Intent.FireSetSetting -> state to listOf(
            SideEffect.SendControlFrame(
                "SET_SETTING",
                Json.encodeToString(
                    kotlinx.serialization.json.JsonObject.serializer(),
                    buildJsonObject {
                        put("key", intent.key)
                        put("value", intent.value)
                    },
                ),
            )
        )
    }

    fun applyAction(state: State, action: Action): Pair<State, List<SideEffect>> = when (action) {
        is Action.AttachedToNode -> state.copy(
            attachedNode = action.nodeId,
            attachedHost = action.host,
            attachedPort = action.port,
        ) to emptyList()

        Action.DetachedFromNode -> state.copy(attachedNode = null) to emptyList()

        is Action.LogLineReceived -> state.copy(logs = (state.logs + action.line).takeLast(5_000)) to emptyList()

        is Action.SnapshotReceived -> {
            // Keep state.links if the MeshExpansionEngine has already populated
            // it — its global view is richer than the attached-node star.
            val nextLinks = if (state.links.isNotEmpty()) state.links else action.links
            state.copy(nodes = action.nodes, links = nextLinks) to emptyList()
        }

        is Action.WebSocketError -> state to listOf(SideEffect.EmitEvent(Event.Error(action.message)))

        is Action.DiscoveryListUpdated ->
            state.copy(mdnsPeers = action.peers, discovered = mergePeers(action.peers, state.snapshotPeers)) to emptyList()

        is Action.SnapshotPeerExpansion ->
            state.copy(snapshotPeers = action.peers, discovered = mergePeers(state.mdnsPeers, action.peers)) to emptyList()

        is Action.MeshExpansionResult ->
            state.copy(
                nodes = action.nodes,
                links = action.links,
                snapshotPeers = action.peers,
                discovered = mergePeers(state.mdnsPeers, action.peers),
            ) to emptyList()

        is Action.SettingsReceived -> state.copy(settings = action.settings) to emptyList()
    }

    private fun mergePeers(a: List<DiscoveredPeer>, b: List<DiscoveredPeer>): List<DiscoveredPeer> {
        // Dedupe by (host, controlPort) — preferring entries that have a non-zero controlPort.
        val byKey = LinkedHashMap<String, DiscoveredPeer>()
        for (p in (a + b)) {
            val key = "${p.host}:${if (p.controlPort > 0) p.controlPort else p.listenPort}"
            val existing = byKey[key]
            if (existing == null || (existing.controlPort == 0 && p.controlPort > 0)) {
                byKey[key] = p
            }
        }
        return byKey.values.sortedBy { it.host + ":" + (if (it.controlPort > 0) it.controlPort else it.listenPort) }
    }
}

