package org.example.peermarket.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import org.example.peermarket.ui.store.Intent
import org.example.peermarket.ui.store.Store

@Composable
fun AppRoot(store: Store) {
    val state by store.state.collectAsStateWithLifecycle()
    MaterialTheme {
        Surface(modifier = Modifier.fillMaxSize()) {
            Column(modifier = Modifier.fillMaxSize().padding(16.dp)) {
                Text("PeerMarket Inspector", style = MaterialTheme.typography.titleLarge)
                Spacer(Modifier.height(8.dp))
                Text(
                    when {
                        state.attachedNode == null ->
                            "Not attached. Use Attach to connect to a node's /control endpoint."
                        else -> "Attached to ${state.attachedNode}"
                    }
                )
                Spacer(Modifier.height(16.dp))
                Button(onClick = { store.dispatch(Intent.AttachTo("127.0.0.1", 7901)) }) {
                    Text("Attach to 127.0.0.1:7901")
                }
            }
        }
    }
}
