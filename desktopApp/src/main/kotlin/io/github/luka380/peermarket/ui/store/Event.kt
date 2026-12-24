package io.github.luka380.peermarket.ui.store

/**
 * One-shot, view-only effect (toast, dialog). NOT folded into state.
 * Consumed by AppRoot via a [kotlinx.coroutines.channels.Channel].
 *
 */
sealed interface Event {
    data class Toast(val message: String) : Event
    data class Error(val message: String) : Event
    data object NodeKilledByUs : Event
}
