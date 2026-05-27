package org.example.peermarket.ui.screens.attach

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import org.example.peermarket.ui.store.Intent
import org.example.peermarket.ui.store.State

@Composable
fun AttachBar(state: State, dispatch: (Intent) -> Unit) {
    var host by remember { mutableStateOf("127.0.0.1") }
    var port by remember { mutableStateOf("7901") }
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text("Node /control:", style = MaterialTheme.typography.titleMedium)
        Spacer(Modifier.width(8.dp))
        OutlinedTextField(host, { host = it }, label = { Text("host") }, modifier = Modifier.width(180.dp))
        Spacer(Modifier.width(8.dp))
        OutlinedTextField(port, { port = it }, label = { Text("port") }, modifier = Modifier.width(110.dp))
        Spacer(Modifier.width(8.dp))
        Button(onClick = {
            port.toIntOrNull()?.let { dispatch(Intent.AttachTo(host, it)) }
        }) { Text(if (state.attachedNode == null) "Attach" else "Re-attach") }
        Spacer(Modifier.width(8.dp))
        OutlinedButton(onClick = { dispatch(Intent.Detach) }, enabled = state.attachedNode != null) {
            Text("Detach")
        }
        Spacer(Modifier.width(16.dp))
        Text(
            text = state.attachedNode?.let { "● ${it.value} @ ${state.attachedHost}:${state.attachedPort}" }
                ?: "○ not attached",
            style = MaterialTheme.typography.bodyMedium,
        )
    }
}
