package org.example.peermarket.ui

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import org.example.peermarket.ui.components.GraphCanvas
import org.example.peermarket.ui.screens.attach.AttachBar
import org.example.peermarket.ui.screens.log.LogPanel
import org.example.peermarket.ui.screens.market.MarketPanel
import org.example.peermarket.ui.store.Store

@Composable
fun AppRoot(store: Store) {
    val state by store.state.collectAsStateWithLifecycle()
    MaterialTheme {
        Surface(Modifier.fillMaxSize()) {
            Column(Modifier.fillMaxSize().padding(12.dp)) {
                AttachBar(state, store::dispatch)
                Spacer(Modifier.height(8.dp))
                Row(Modifier.fillMaxWidth().weight(1f)) {
                    // Left: graph
                    Surface(
                        Modifier.weight(2f).fillMaxHeight().padding(end = 8.dp),
                        tonalElevation = 1.dp,
                    ) {
                        GraphCanvas(state, store::dispatch)
                    }
                    // Right: market panel
                    Surface(
                        Modifier.weight(1f).fillMaxHeight(),
                        tonalElevation = 1.dp,
                    ) {
                        MarketPanel(state, store::dispatch)
                    }
                }
                Spacer(Modifier.height(8.dp))
                // Bottom: log tail
                Surface(
                    Modifier.fillMaxWidth().height(220.dp),
                    color = Color(0xFF101418),
                    tonalElevation = 2.dp,
                ) {
                    LogPanel(state)
                }
            }
        }
    }
}
