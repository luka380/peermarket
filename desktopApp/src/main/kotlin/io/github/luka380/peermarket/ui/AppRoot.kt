package io.github.luka380.peermarket.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import io.github.luka380.peermarket.ui.components.Panel
import io.github.luka380.peermarket.ui.components.RingGraph
import io.github.luka380.peermarket.ui.screens.ConnectBar
import io.github.luka380.peermarket.ui.screens.LogPanel
import io.github.luka380.peermarket.ui.screens.MarketPanel
import io.github.luka380.peermarket.ui.screens.NodePanel
import io.github.luka380.peermarket.ui.store.Intent
import io.github.luka380.peermarket.ui.store.State
import io.github.luka380.peermarket.ui.theme.LocalSignals
import io.github.luka380.peermarket.ui.theme.PeerMarketTheme
import kotlinx.coroutines.flow.Flow

@Composable
fun AppRoot(state: State, notices: Flow<String>, dispatch: (Intent) -> Unit) {
    PeerMarketTheme(state.theme) {
        val snackbar = remember { SnackbarHostState() }
        LaunchedEffect(notices) { notices.collect { snackbar.showSnackbar(it, withDismissAction = true) } }
        Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
            Box {
                Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    ConnectBar(state, dispatch)
                    Box(Modifier.fillMaxWidth().height(3.dp)) {
                        if (state.running.isNotEmpty()) LinearProgressIndicator(Modifier.fillMaxWidth())
                    }
                    Row(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            Panel("Ring", Modifier.weight(3f).fillMaxWidth()) {
                                if (state.nodes.isEmpty()) {
                                    Text(
                                        "The nodes appear here once you are connected.",
                                        color = LocalSignals.current.quiet,
                                    )
                                } else {
                                    RingGraph(state.nodes, state.attached) { dispatch(Intent.Attach(it)) }
                                }
                            }
                            LogPanel(state, dispatch, Modifier.weight(2f).fillMaxWidth())
                        }
                        NodePanel(state.attachedNode, dispatch, Modifier.width(370.dp).fillMaxHeight())
                        MarketPanel(state, dispatch, Modifier.width(430.dp).fillMaxHeight())
                    }
                }
                SnackbarHost(snackbar, Modifier.align(Alignment.BottomCenter))
            }
        }
    }
}
