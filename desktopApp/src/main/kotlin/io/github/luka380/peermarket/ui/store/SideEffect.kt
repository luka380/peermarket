package io.github.luka380.peermarket.ui.store

import io.github.luka380.peermarket.shared.id.NodeId

/**
 * Imperative instruction emitted by the reducer for the effect runtime to
 * execute. Side effects never mutate state directly — they translate into
 * [Action]s that re-enter the reducer.
 */
sealed interface SideEffect {
    data class OpenWebSocket(val host: String, val port: Int) : SideEffect
    data object CloseWebSocket : SideEffect
    data class SendControlFrame(val typeTag: String, val jsonBody: String) : SideEffect
    /** Open a fresh /control WS to [host]:[port], send one frame, close. Used
     *  for commands aimed at nodes other than the currently-attached one. */
    data class SendOneShotControlFrame(
        val host: String, val port: Int,
        val typeTag: String, val jsonBody: String,
    ) : SideEffect
    data class KillRemote(val target: NodeId) : SideEffect
    data class EmitEvent(val event: Event) : SideEffect
}
