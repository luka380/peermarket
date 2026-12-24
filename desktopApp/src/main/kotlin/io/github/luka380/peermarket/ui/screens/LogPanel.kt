package io.github.luka380.peermarket.ui.screens

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import io.github.luka380.peermarket.ui.components.Field
import io.github.luka380.peermarket.ui.components.Panel
import io.github.luka380.peermarket.ui.store.Intent
import io.github.luka380.peermarket.ui.store.State
import io.github.luka380.peermarket.ui.theme.LocalSignals

/** The lines that the attached node prints, newest at the bottom. */
@Composable
fun LogPanel(state: State, dispatch: (Intent) -> Unit, modifier: Modifier = Modifier) {
    var filter by remember { mutableStateOf("") }
    val lines = state.lines.filter { it.contains(filter, ignoreCase = true) }
    val list = rememberLazyListState()
    LaunchedEffect(lines.size, lines.lastOrNull()) {
        if (lines.isNotEmpty()) list.scrollToItem(lines.size - 1)
    }
    Panel(
        "Lines of the node",
        modifier,
        actions = {
            Field(filter, { filter = it }, "Filter", Modifier.width(200.dp))
            TextButton({ dispatch(Intent.ClearLines) }, enabled = state.lines.isNotEmpty()) { Text("Clear") }
        },
    ) {
        SelectionContainer {
            LazyColumn(Modifier.fillMaxSize().padding(top = 6.dp), list) {
                items(lines) { line ->
                    Text(
                        line,
                        color = colorOf(line),
                        fontFamily = FontFamily.Monospace,
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
            }
        }
    }
}

@Composable
private fun colorOf(line: String): Color {
    val signals = LocalSignals.current
    val tag = line.substringBefore(']')
    return when {
        "STRONG" in tag || "ERROR" in tag || (tag.endsWith("-FAIL") && "WEAK" !in tag) -> signals.bad
        "WEAK" in tag || "UNKNOWN" in tag || "ABANDONED" in tag || "TAKEOVER" in tag -> signals.warning
        "SUCCESS" in tag || "MARKET-LIST" in tag -> signals.good
        "NODE" in tag || "NEIGHBORS" in tag -> signals.quiet
        else -> MaterialTheme.colorScheme.onSurface
    }
}
