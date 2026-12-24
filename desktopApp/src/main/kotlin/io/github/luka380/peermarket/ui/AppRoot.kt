package io.github.luka380.peermarket.ui

import androidx.compose.foundation.layout.*
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.luka380.peermarket.ui.components.GraphCanvas
import io.github.luka380.peermarket.ui.screens.attach.AttachBar
import io.github.luka380.peermarket.ui.screens.log.LogPanel
import io.github.luka380.peermarket.ui.screens.market.MarketPanel
import io.github.luka380.peermarket.ui.store.Store

/** Custom dark palette so every panel paints on the same backdrop —
 *  no half-black region from a mismatched LogPanel vs default light theme. */
private val InspectorScheme = darkColorScheme(
    primary       = Color(0xFF7CB7FF),
    onPrimary     = Color(0xFF003258),
    secondary     = Color(0xFFB7C9DA),
    background    = Color(0xFF0F1218),
    onBackground  = Color(0xFFE6E9EF),
    surface       = Color(0xFF161A22),
    onSurface     = Color(0xFFE6E9EF),
    surfaceVariant = Color(0xFF202632),
    onSurfaceVariant = Color(0xFFCBD2DC),
    outline       = Color(0xFF3A4250),
)

@Composable
fun AppRoot(store: Store) {
    val state by store.state.collectAsStateWithLifecycle()

    // First-run convenience: if discovery turns up at least one node and the
    // user hasn't attached anywhere yet, attach to the first one automatically.
    // The user can Detach + pick another from the dropdown at any time.
    LaunchedEffect(state.discovered, state.attachedNode) {
        if (state.attachedNode == null && state.discovered.isNotEmpty()) {
            val p = state.discovered.firstOrNull { it.controlPort > 0 } ?: return@LaunchedEffect
            store.dispatch(io.github.luka380.peermarket.ui.store.Intent.AttachTo(p.host, p.controlPort))
        }
    }

    MaterialTheme(colorScheme = InspectorScheme) {
        Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
            Column(Modifier.fillMaxSize().padding(12.dp)) {
                AttachBar(state, store::dispatch)
                Spacer(Modifier.height(8.dp))
                Row(Modifier.fillMaxWidth().weight(1f)) {
                    Surface(
                        Modifier.weight(2f).fillMaxHeight().padding(end = 8.dp),
                        color = MaterialTheme.colorScheme.surface,
                        tonalElevation = 1.dp,
                    ) {
                        GraphCanvas(state, store::dispatch)
                    }
                    Surface(
                        Modifier.weight(1f).fillMaxHeight(),
                        color = MaterialTheme.colorScheme.surface,
                        tonalElevation = 1.dp,
                    ) {
                        MarketPanel(state, store::dispatch)
                    }
                }
                Spacer(Modifier.height(8.dp))
                Surface(
                    Modifier.fillMaxWidth().height(220.dp),
                    color = MaterialTheme.colorScheme.surfaceVariant,
                    tonalElevation = 2.dp,
                ) {
                    LogPanel(state)
                }
            }
        }
    }
}
