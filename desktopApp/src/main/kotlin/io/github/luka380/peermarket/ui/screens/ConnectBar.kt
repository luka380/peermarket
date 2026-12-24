package io.github.luka380.peermarket.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import io.github.luka380.peermarket.ui.cluster.Entrance
import io.github.luka380.peermarket.ui.components.Field
import io.github.luka380.peermarket.ui.store.Connection
import io.github.luka380.peermarket.ui.store.Intent
import io.github.luka380.peermarket.ui.store.State
import io.github.luka380.peermarket.ui.store.ThemeChoice
import io.github.luka380.peermarket.ui.theme.LocalSignals

private const val GATEWAY = "127.0.0.1:7700"
private const val NODE = "127.0.0.1:7901"

@Composable
fun ConnectBar(state: State, dispatch: (Intent) -> Unit) {
    // Kept here, so that it is still there after a connection that has failed or ended.
    val form = remember { ConnectFormState() }
    Row(
        Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text("PeerMarket", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
        when (val connection = state.connection) {
            Connection.None -> ConnectForm(form, dispatch)

            is Connection.Opening -> {
                Text("Connecting to ${connection.entrance.host}:${connection.entrance.port} …")
                OutlinedButton({ dispatch(Intent.Disconnect) }) { Text("Cancel") }
                Spacer(Modifier.weight(1f))
            }

            is Connection.Open -> {
                val count = state.nodes.size
                Text(
                    "$count ${if (count == 1) "node" else "nodes"} at " +
                        "${connection.entrance.host}:${connection.entrance.port}",
                    color = LocalSignals.current.good,
                )
                OutlinedButton({ dispatch(Intent.Disconnect) }) { Text("Disconnect") }
                Spacer(Modifier.weight(1f))
            }
        }
        ThemeSwitch(state.theme, dispatch)
    }
}

private class ConnectFormState {
    var gateway by mutableStateOf(true)
        private set
    var address by mutableStateOf(GATEWAY)

    fun choose(useGateway: Boolean) {
        if (address == GATEWAY || address == NODE) address = if (useGateway) GATEWAY else NODE
        gateway = useGateway
    }
}

@Composable
private fun RowScope.ConnectForm(form: ConnectFormState, dispatch: (Intent) -> Unit) {
    val entrance = Entrance.parse(form.address, form.gateway)
    FilterChip(form.gateway, { form.choose(true) }, { Text("Docker gateway") })
    FilterChip(!form.gateway, { form.choose(false) }, { Text("Single node") })
    Field(
        form.address,
        { form.address = it },
        "Address",
        Modifier.width(240.dp),
        problem = "host:port".takeIf { entrance == null },
    )
    Button({ entrance?.let { dispatch(Intent.Connect(it)) } }, enabled = entrance != null) { Text("Connect") }
    Spacer(Modifier.weight(1f))
}

@Composable
private fun ThemeSwitch(theme: ThemeChoice, dispatch: (Intent) -> Unit) {
    val next = ThemeChoice.entries[(theme.ordinal + 1) % ThemeChoice.entries.size]
    TextButton({ dispatch(Intent.ChooseTheme(next)) }) { Text("Theme: ${theme.label}") }
}
