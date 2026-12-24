package io.github.luka380.peermarket.ui

import androidx.compose.runtime.getValue
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.application
import androidx.compose.ui.window.rememberWindowState
import androidx.lifecycle.compose.collectAsStateWithLifecycle

fun main() {
    AppSession().use { session ->
        application {
            val state by session.store.state.collectAsStateWithLifecycle()
            Window(::exitApplication, rememberWindowState(width = 1440.dp, height = 900.dp), title = "PeerMarket") {
                AppRoot(state, session.notices, session.store::dispatch)
            }
        }
    }
}
