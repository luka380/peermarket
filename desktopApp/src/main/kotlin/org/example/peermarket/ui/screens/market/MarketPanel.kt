package org.example.peermarket.ui.screens.market

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import org.example.peermarket.shared.id.NodeId
import org.example.peermarket.ui.store.Intent
import org.example.peermarket.ui.store.State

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
        SubscribeForm(dispatch)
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
private fun SubscribeForm(dispatch: (Intent) -> Unit) {
    var host by remember { mutableStateOf("127.0.0.1") }
    var port by remember { mutableStateOf("") }
    Text("subscribe", style = MaterialTheme.typography.titleSmall)
    Spacer(Modifier.height(4.dp))
    OutlinedTextField(host, { host = it }, label = { Text("publisher host") }, modifier = Modifier.fillMaxWidth())
    Spacer(Modifier.height(4.dp))
    OutlinedTextField(port, { port = it }, label = { Text("publisher port") }, modifier = Modifier.fillMaxWidth())
    Spacer(Modifier.height(4.dp))
    Button(onClick = {
        val p = port.toIntOrNull() ?: return@Button
        dispatch(Intent.FireSubscribe(host, p))
        port = ""
    }) { Text("Subscribe") }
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
