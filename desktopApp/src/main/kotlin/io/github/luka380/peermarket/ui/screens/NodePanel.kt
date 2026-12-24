package io.github.luka380.peermarket.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import io.github.luka380.peermarket.shared.Shards
import io.github.luka380.peermarket.shared.protocol.NeighbourStatus
import io.github.luka380.peermarket.shared.protocol.NodeStatus
import io.github.luka380.peermarket.ui.cluster.short
import io.github.luka380.peermarket.ui.components.Field
import io.github.luka380.peermarket.ui.components.Panel
import io.github.luka380.peermarket.ui.components.Title
import io.github.luka380.peermarket.ui.store.Intent
import io.github.luka380.peermarket.ui.theme.LocalSignals

/** What the attached node knows and stores, its settings, and two ways to end it. */
@Composable
fun NodePanel(node: NodeStatus?, dispatch: (Intent) -> Unit, modifier: Modifier = Modifier) {
    Panel(node?.self?.id?.value ?: "No node chosen", modifier) {
        if (node == null) {
            Text("Connect to a cluster and choose a node in the ring.", color = LocalSignals.current.quiet)
            return@Panel
        }
        key(node.self.id) {
            Column(
                Modifier.verticalScroll(rememberScrollState()).padding(top = 4.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Text(
                    "${node.self.host}:${node.self.port} · copies of ${node.shards} of ${Shards.COUNT} shards",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                EndButtons(dispatch)
                Copies(node)
                HorizontalDivider()
                Title("Neighbours, with simulated delay")
                for (neighbour in node.neighbours) {
                    key(neighbour.peer.id) { NeighbourRow(neighbour, node.settings[SIMULATE] == "true", dispatch) }
                }
                HorizontalDivider()
                Title("Settings")
                for ((name, value) in node.settings) key(name) { SettingRow(name, value, dispatch) }
            }
        }
    }
}

private const val SIMULATE = "latency.simulate"
private const val MAX_DELAY_MS = 1_000f

@Composable
private fun Copies(node: NodeStatus) {
    if (node.listingCount > 0) Title("Listings stored here: ${node.listingCount}")
    for (listing in node.listings) {
        Text(
            "${listing.name}: ${listing.remaining} left, sold by ${listing.owner.short()}",
            style = MaterialTheme.typography.bodySmall,
        )
    }
}

@Composable
private fun NeighbourRow(neighbour: NeighbourStatus, simulated: Boolean, dispatch: (Intent) -> Unit) {
    val slider =
        remember(neighbour.simulatedDelayMs) {
            SliderState(neighbour.simulatedDelayMs.toFloat().coerceAtMost(MAX_DELAY_MS), trackRange = 0f..MAX_DELAY_MS)
        }
    val state = if (neighbour.suspected) "suspected" else "round trip ${neighbour.roundTripMs ?: "?"} ms"
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Column(Modifier.width(130.dp)) {
            Text(neighbour.peer.id.short(), style = MaterialTheme.typography.bodyMedium)
            Text(
                state,
                style = MaterialTheme.typography.bodySmall,
                color = if (neighbour.suspected) LocalSignals.current.warning else LocalSignals.current.quiet,
            )
        }
        Slider(
            slider,
            { slider.value = it },
            Modifier.weight(1f).semantics { contentDescription = "Delay to ${neighbour.peer.id}" },
            enabled = simulated,
            onValueChangeFinished = { dispatch(Intent.SetDelay(neighbour.peer.id, slider.value.toInt())) },
        )
        Text("${slider.value.toInt()} ms", Modifier.width(64.dp), style = MaterialTheme.typography.bodySmall)
    }
}

@Composable
private fun SettingRow(name: String, value: String, dispatch: (Intent) -> Unit) {
    var edited by remember(value) { mutableStateOf(value) }
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Field(edited, { edited = it }, name, Modifier.weight(1f))
        Button(
            { dispatch(Intent.Run("set $name ${edited.trim()}")) },
            enabled = edited != value && edited.isNotBlank() && ' ' !in edited.trim(),
        ) { Text("Set") }
    }
}

@Composable
private fun EndButtons(dispatch: (Intent) -> Unit) {
    var question by remember { mutableStateOf<Ending?>(null) }
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        for (ending in Ending.entries) OutlinedButton({ question = ending }) { Text(ending.label) }
    }
    question?.let { ending ->
        AlertDialog(
            onDismissRequest = { question = null },
            title = { Text("${ending.label}?") },
            text = { Text(ending.explanation) },
            confirmButton = {
                Button(
                    {
                        question = null
                        dispatch(ending.intent)
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error),
                ) { Text(ending.confirmation) }
            },
            dismissButton = { TextButton({ question = null }) { Text("Cancel") } },
        )
    }
}

private enum class Ending(val label: String, val confirmation: String, val explanation: String, val intent: Intent) {
    STOP(
        "Stop node",
        "Stop",
        "The node hands its shards and listings to others and leaves the network.",
        Intent.Run("stop"),
    ),
    CRASH(
        "Crash node",
        "Crash",
        "The process ends at once without telling anybody. The others notice and take over after some seconds.",
        Intent.Crash,
    ),
}
