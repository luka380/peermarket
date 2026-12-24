package io.github.luka380.peermarket.ui.screens.attach

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import io.github.luka380.peermarket.ui.store.DiscoveredPeer
import io.github.luka380.peermarket.ui.store.Intent
import io.github.luka380.peermarket.ui.store.State

/**
 * Pure-P2P attach bar. Two rows:
 *   • Row 1 — discovered dropdown (mDNS + snapshot expansion) + status chips.
 *   • Row 2 — manual host:port entry, for setups where mDNS doesn't bridge
 *             (Docker Desktop on macOS, remote nodes, etc).
 *
 * Attaching to ANY one node populates the dropdown with everything that node
 * sees, so the manual entry is only needed for the very first contact.
 */
@Composable
fun AttachBar(state: State, dispatch: (Intent) -> Unit) {
    var expanded by remember { mutableStateOf(false) }
    var selected by remember(state.discovered) {
        mutableStateOf(
            state.discovered.firstOrNull { it.controlPort > 0 } ?: state.discovered.firstOrNull(),
        )
    }
    // Default to the first published docker port; users can change to whatever.
    var manualHost by remember { mutableStateOf("127.0.0.1") }
    var manualPort by remember { mutableStateOf("7911") }

    Column(Modifier.fillMaxWidth()) {
        // --- Row 1: discovery dropdown + attach/detach + status ---
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Discovered nodes:", style = MaterialTheme.typography.titleMedium)
            Spacer(Modifier.width(8.dp))

            Box {
                OutlinedButton(
                    onClick = { expanded = true },
                    enabled = state.discovered.isNotEmpty(),
                ) {
                    Text(
                        selected?.let { peerLabel(it) }
                            ?: if (state.discovered.isEmpty()) "(none yet — use Connect below)"
                            else "Pick a node",
                    )
                }
                DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
                    for (peer in state.discovered) {
                        DropdownMenuItem(
                            text = { Text(peerLabel(peer), fontFamily = FontFamily.Monospace) },
                            onClick = { selected = peer; expanded = false },
                        )
                    }
                }
            }
            Spacer(Modifier.width(8.dp))
            Button(
                onClick = {
                    val p = selected ?: return@Button
                    val port = if (p.controlPort > 0) p.controlPort else p.listenPort
                    dispatch(Intent.AttachTo(p.host, port))
                },
                enabled = selected != null,
            ) { Text(if (state.attachedNode == null) "Attach" else "Re-attach") }

            Spacer(Modifier.width(8.dp))
            OutlinedButton(onClick = { dispatch(Intent.Detach) }, enabled = state.attachedNode != null) {
                Text("Detach")
            }

            Spacer(Modifier.weight(1f))
            AssistChip(onClick = {}, label = { Text("${state.discovered.size} total") })
            Spacer(Modifier.width(4.dp))
            AssistChip(
                onClick = {}, enabled = state.mdnsPeers.isNotEmpty(),
                label = { Text("mDNS ${state.mdnsPeers.size}") },
            )
            Spacer(Modifier.width(4.dp))
            AssistChip(
                onClick = {}, enabled = state.snapshotPeers.isNotEmpty(),
                label = { Text("snapshot ${state.snapshotPeers.size}") },
            )
        }

        Spacer(Modifier.height(6.dp))

        // --- Row 2: manual seed entry ---
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Connect to any node:", style = MaterialTheme.typography.bodyMedium)
            Spacer(Modifier.width(8.dp))
            OutlinedTextField(
                manualHost, { manualHost = it },
                label = { Text("host") },
                singleLine = true,
                modifier = Modifier.width(180.dp),
            )
            Spacer(Modifier.width(6.dp))
            OutlinedTextField(
                manualPort, { manualPort = it },
                label = { Text("control port") },
                singleLine = true,
                modifier = Modifier.width(130.dp),
            )
            Spacer(Modifier.width(6.dp))
            OutlinedButton(
                onClick = {
                    val p = manualPort.toIntOrNull() ?: return@OutlinedButton
                    dispatch(Intent.AttachTo(manualHost.trim(), p))
                },
            ) { Text("Connect") }
            Spacer(Modifier.width(16.dp))
            Text(
                text = state.attachedNode?.let {
                    "● attached: ${it.value.take(12)}… @ ${state.attachedHost}:${state.attachedPort}"
                } ?: "○ not attached  ·  (Docker on macOS: 127.0.0.1 + 7911..7922; local cluster: 127.0.0.1 + 7901..)",
                style = MaterialTheme.typography.bodySmall,
            )
        }
    }
}

private fun peerLabel(p: DiscoveredPeer): String {
    val portShown = if (p.controlPort > 0) p.controlPort else p.listenPort
    val idShort = p.nodeId.take(8)
    return "$idShort…  ${p.host}:$portShown"
}
