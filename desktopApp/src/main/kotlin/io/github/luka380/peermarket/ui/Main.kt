package io.github.luka380.peermarket.ui

import androidx.compose.runtime.remember
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.application
import androidx.compose.ui.window.rememberWindowState
import io.github.luka380.peermarket.ui.discovery.HarnessClient
import io.github.luka380.peermarket.ui.discovery.HarnessDiscoveryEngine
import io.github.luka380.peermarket.ui.discovery.MeshExpansionEngine
import io.github.luka380.peermarket.ui.store.Store
import io.github.luka380.peermarket.ui.store.effects.WebSocketEffectHandler

fun main() = application {
    val store = remember { Store() }
    val harness = remember { HarnessClient() }
    remember { WebSocketEffectHandler(store, harness = harness) }
    // The harness sidecar runs inside the docker bridge, browses mDNS there,
    // and exposes (a) GET /peers and (b) /tunnel/{host}/{port}/{path} on one
    // host-published port. We use it as a NAT-like gateway:
    //   • HarnessDiscoveryEngine polls /peers → fills the dropdown.
    //   • MeshExpansionEngine routes every snapshot probe through the tunnel.
    //   • WebSocketEffectHandler routes every /control attach through it too.
    val discovery = remember { HarnessDiscoveryEngine(store, harness = harness).also { it.start() } }
    val mesh = remember { MeshExpansionEngine(store, harness = harness).also { it.start() } }
    val windowState = rememberWindowState(width = 1400.dp, height = 880.dp)
    Window(
        state = windowState,
        onCloseRequest = {
            discovery.stop(); mesh.stop()
            exitApplication()
        },
        title = "PeerMarket — Inspector",
    ) {
        AppRoot(store)
    }
}
