package org.example.peermarket.ui

import androidx.compose.runtime.remember
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.application
import org.example.peermarket.ui.store.Store

fun main() = application {
    val store = remember { Store() }
    Window(
        onCloseRequest = ::exitApplication,
        title = "PeerMarket — Inspector",
    ) {
        AppRoot(store)
    }
}
