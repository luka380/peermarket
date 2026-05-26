package org.example.peermarket.ui.store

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
                        put("peer_id", intent.peer.value)
                        put("latency_ms", intent.ms)
                    },
                ),
            )
        )

        is Intent.KillNode -> state to listOf(
            SideEffect.KillRemote(intent.target),
            SideEffect.EmitEvent(Event.NodeKilledByUs),
        )

        is Intent.SetField -> state.copy(pendingForms = intent.update(state.pendingForms)) to emptyList()
    }

    fun applyAction(state: State, action: Action): Pair<State, List<SideEffect>> = when (action) {
        is Action.AttachedToNode -> state.copy(
            attachedNode = action.nodeId,
            attachedHost = action.host,
            attachedPort = action.port,
        ) to emptyList()

        Action.DetachedFromNode -> state.copy(attachedNode = null) to emptyList()

        is Action.LogLineReceived -> state.copy(logs = (state.logs + action.line).takeLast(5_000)) to emptyList()

        is Action.SnapshotReceived -> state.copy(nodes = action.nodes, links = action.links) to emptyList()

        is Action.WebSocketError -> state to listOf(SideEffect.EmitEvent(Event.Error(action.message)))
    }
}

