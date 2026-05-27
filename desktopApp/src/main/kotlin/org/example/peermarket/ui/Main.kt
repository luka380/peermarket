package org.example.peermarket.ui

import androidx.compose.runtime.remember
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.application
import org.example.peermarket.ui.store.Store
import org.example.peermarket.ui.store.effects.WebSocketEffectHandler

fun main() = application {
    val store = remember { Store() }
    // Hook the WebSocket effect handler — sends SideEffects out, raises Actions in.
    remember { WebSocketEffectHandler(store) }
    Window(
        onCloseRequest = ::exitApplication,
        title = "PeerMarket — Inspector",
    ) {
        AppRoot(store)
    }
}
