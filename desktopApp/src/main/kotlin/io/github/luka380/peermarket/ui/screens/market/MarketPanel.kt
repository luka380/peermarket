package io.github.luka380.peermarket.ui.screens.market

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import io.github.luka380.peermarket.shared.id.NodeId
import io.github.luka380.peermarket.ui.store.Intent
import io.github.luka380.peermarket.ui.store.State

@Composable
fun MarketPanel(state: State, dispatch: (Intent) -> Unit) {
    val scroll = rememberScrollState()
    Column(Modifier.fillMaxSize().padding(12.dp).verticalScroll(scroll)) {
        Text("Commands", style = MaterialTheme.typography.titleMedium)
        if (state.attachedNode == null) {
            Spacer(Modifier.height(8.dp))
            Text("Attach to a node to send commands.", style = MaterialTheme.typography.bodySmall)
            return@Column
        }
        Spacer(Modifier.height(8.dp))
        ListItemForm(dispatch)
        HorizontalDivider(Modifier.padding(vertical = 8.dp))
        SearchForm(dispatch)
        HorizontalDivider(Modifier.padding(vertical = 8.dp))
        SubscribeForm(state, dispatch)
        HorizontalDivider(Modifier.padding(vertical = 8.dp))
        BuyForm(dispatch)
        HorizontalDivider(Modifier.padding(vertical = 8.dp))
        StopButton(dispatch)
    }
}

@Composable
private fun ListItemForm(dispatch: (Intent) -> Unit) {
    var name by remember { mutableStateOf("") }
    var qty  by remember { mutableStateOf("") }
    Text("list_item", style = MaterialTheme.typography.titleSmall)
    Spacer(Modifier.height(4.dp))
    OutlinedTextField(name, { name = it }, label = { Text("name") }, modifier = Modifier.fillMaxWidth())
    Spacer(Modifier.height(4.dp))
    OutlinedTextField(qty,  { qty = it  }, label = { Text("qty")  }, modifier = Modifier.fillMaxWidth())
    Spacer(Modifier.height(4.dp))
    Button(onClick = {
        val q = qty.toIntOrNull() ?: return@Button
        if (name.isNotBlank()) {
            dispatch(Intent.FireListItem(name, q))
            name = ""; qty = ""
        }
    }) { Text("Publish") }
}

@Composable
private fun SearchForm(dispatch: (Intent) -> Unit) {
    var name by remember { mutableStateOf("") }
    Text("search", style = MaterialTheme.typography.titleSmall)
    Spacer(Modifier.height(4.dp))
    OutlinedTextField(name, { name = it }, label = { Text("name contains") }, modifier = Modifier.fillMaxWidth())
    Spacer(Modifier.height(4.dp))
    Button(onClick = {
        if (name.isNotBlank()) { dispatch(Intent.FireSearch(name)); name = "" }
    }) { Text("Search") }
}

@Composable
private fun SubscribeForm(state: State, dispatch: (Intent) -> Unit) {
    var expanded by remember { mutableStateOf(false) }
    var picked by remember(state.discovered) { mutableStateOf(state.discovered.firstOrNull()) }
    Text("subscribe", style = MaterialTheme.typography.titleSmall)
    Spacer(Modifier.height(4.dp))
    Text("Publisher (uses host:listenPort, not control port):", style = MaterialTheme.typography.bodySmall)
    Spacer(Modifier.height(4.dp))
    Box {
        OutlinedButton(onClick = { expanded = true }, enabled = state.discovered.isNotEmpty()) {
            Text(picked?.let { "${it.host}:${it.listenPort}" } ?: "Pick a publisher")
        }
        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            for (p in state.discovered) {
                DropdownMenuItem(
                    text = { Text("${p.nodeId.take(8)}…  ${p.host}:${p.listenPort}") },
                    onClick = { picked = p; expanded = false },
                )
            }
        }
    }
    Spacer(Modifier.height(4.dp))
    Button(
        onClick = {
            val p = picked ?: return@Button
            dispatch(Intent.FireSubscribe(p.host, p.listenPort))
        },
        enabled = picked != null,
    ) { Text("Subscribe") }
}

@Composable
private fun BuyForm(dispatch: (Intent) -> Unit) {
    var itemId by remember { mutableStateOf("") }
    var qty    by remember { mutableStateOf("") }
    Text("buy", style = MaterialTheme.typography.titleSmall)
    Spacer(Modifier.height(4.dp))
    OutlinedTextField(itemId, { itemId = it }, label = { Text("item_id") }, modifier = Modifier.fillMaxWidth())
    Spacer(Modifier.height(4.dp))
    OutlinedTextField(qty,    { qty = it    }, label = { Text("qty")     }, modifier = Modifier.fillMaxWidth())
    Spacer(Modifier.height(4.dp))
    Button(onClick = {
        val q = qty.toIntOrNull() ?: return@Button
        if (itemId.isNotBlank()) { dispatch(Intent.FireBuy(itemId, q)); itemId = ""; qty = "" }
    }) { Text("Buy") }
}

@Composable
private fun StopButton(dispatch: (Intent) -> Unit) {
    OutlinedButton(onClick = {
        dispatch(Intent.KillNode(NodeId("self")))
    }) { Text("Stop attached node") }
}
