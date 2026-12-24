package io.github.luka380.peermarket.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import io.github.luka380.peermarket.shared.Limits
import io.github.luka380.peermarket.ui.components.Field
import io.github.luka380.peermarket.ui.components.Panel
import io.github.luka380.peermarket.ui.components.Title
import io.github.luka380.peermarket.ui.store.Intent
import io.github.luka380.peermarket.ui.store.SearchResult
import io.github.luka380.peermarket.ui.store.SearchState
import io.github.luka380.peermarket.ui.store.State
import io.github.luka380.peermarket.ui.theme.LocalSignals

private const val MAX_SHOWN = 50

/** Everything a person can do in the market, carried out by the attached node. */
@Composable
fun MarketPanel(state: State, dispatch: (Intent) -> Unit, modifier: Modifier = Modifier) {
    val run = { command: String -> dispatch(Intent.Run(command)) }
    val enabled = state.attached != null
    Panel("Market", modifier) {
        Column(
            Modifier.verticalScroll(rememberScrollState()).padding(top = 8.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Search(state.search, enabled, run)
            HorizontalDivider()
            Sell(enabled, run)
            HorizontalDivider()
            Subscribe(state, enabled, run)
        }
    }
}

@Composable
private fun Search(search: SearchState?, enabled: Boolean, run: (String) -> Unit) {
    var text by remember { mutableStateOf("") }
    val valid = Limits.isName(text)
    FormRow {
        Field(text, { text = it }, "Search by name", Modifier.weight(1f), nameProblem(text))
        Button({ run("search \"$text\"") }, enabled = enabled && valid) { Text("Search") }
    }
    if (search == null) return
    val count = search.results.size
    val summary =
        when {
            search.phase != SearchState.Phase.DONE -> "Searching for \"${search.text}\" …"
            count == 0 -> "Nothing found for \"${search.text}\""
            count > MAX_SHOWN -> "The first $MAX_SHOWN of $count results for \"${search.text}\""
            else -> "$count ${if (count == 1) "result" else "results"} for \"${search.text}\""
        }
    Text(summary, color = LocalSignals.current.quiet, style = MaterialTheme.typography.bodyMedium)
    for (result in search.results.take(MAX_SHOWN)) key(result.item) { ResultRow(result, enabled, run) }
}

@Composable
private fun ResultRow(result: SearchResult, enabled: Boolean, run: (String) -> Unit) {
    var quantity by remember(result.item) { mutableStateOf("1") }
    val valid = isQuantity(quantity)
    FormRow {
        Column(Modifier.weight(1f)) {
            Text(result.name, style = MaterialTheme.typography.bodyLarge)
            Text(
                "${result.quantity} left · ${result.item} · sold by ${result.owner}",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Field(quantity, { quantity = it }, "Quantity", Modifier.width(116.dp), "Number".takeUnless { valid })
        Button({ run("buy ${result.item} $quantity") }, enabled = enabled && valid) { Text("Buy") }
    }
}

@Composable
private fun Sell(enabled: Boolean, run: (String) -> Unit) {
    var id by remember { mutableStateOf("") }
    var name by remember { mutableStateOf("") }
    var quantity by remember { mutableStateOf("") }
    val valid = Limits.isIdentifier(id) && Limits.isName(name) && isQuantity(quantity)
    Title("Offer something")
    Field(name, { name = it }, "Name", Modifier.fillMaxWidth(), nameProblem(name))
    FormRow {
        Field(
            id,
            { id = it },
            "Item id",
            Modifier.weight(1f),
            "Letters, digits, . _ -".takeUnless { Limits.isIdentifier(id) },
        )
        Field(quantity, {
            quantity = it
        }, "Quantity", Modifier.width(116.dp), "Number".takeUnless { isQuantity(quantity) })
        Button(
            {
                run("list_item $id \"$name\" $quantity")
                id = ""
                name = ""
                quantity = ""
            },
            enabled = enabled && valid,
        ) { Text("Offer") }
    }
}

@Composable
private fun Subscribe(state: State, enabled: Boolean, run: (String) -> Unit) {
    var address by remember { mutableStateOf("") }
    val port = address.substringAfterLast(':', "").toIntOrNull()
    val valid = address.substringBeforeLast(':', "").isNotBlank() && ' ' !in address && port in 1..65535
    val example = state.nodes.values.firstOrNull { it.self.id != state.attached }?.self
    Title("Hear about new offers of a node")
    Field(
        address,
        { address = it },
        "Its address",
        Modifier.fillMaxWidth(),
        "host:port".takeUnless { valid },
        placeholder = example?.let { "${it.host}:${it.port}" }.orEmpty(),
    )
    FormRow {
        Button({ run("subscribe $address") }, enabled = enabled && valid) { Text("Subscribe") }
        OutlinedButton({ run("unsubscribe $address") }, enabled = enabled && valid) { Text("Unsubscribe") }
    }
}

@Composable
private fun FormRow(content: @Composable RowScope.() -> Unit) {
    Row(
        Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
        content = content,
    )
}

private fun nameProblem(text: String): String? =
    "At most ${Limits.MAX_NAME_LENGTH} characters, no quotes".takeUnless { Limits.isName(text) }

private fun isQuantity(text: String): Boolean = text.toIntOrNull()?.let(Limits::isQuantity) ?: false
