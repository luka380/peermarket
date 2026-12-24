package io.github.luka380.peermarket.ui.screens.log

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch
import io.github.luka380.peermarket.ui.store.State

@Composable
fun LogPanel(state: State) {
    val listState = rememberLazyListState()
    val scope = rememberCoroutineScope()

    LaunchedEffect(state.logs.size) {
        if (state.logs.isNotEmpty()) {
            scope.launch { listState.animateScrollToItem(state.logs.lastIndex) }
        }
    }

    Box(Modifier.fillMaxSize().padding(8.dp)) {
        LazyColumn(state = listState, modifier = Modifier.fillMaxSize()) {
            items(state.logs) { line ->
                Text(
                    text = line,
                    color = colorFor(line),
                    fontFamily = FontFamily.Monospace,
                    fontSize = 12.sp,
                )
            }
        }
    }
}

private fun colorFor(line: String): Color = when {
    line.startsWith("[MARKET-BUY-SUCCESS]")      -> Color(0xFF81C784)
    line.startsWith("[MARKET-BUY-FAIL]")          -> Color(0xFFE57373)
    line.startsWith("[SYS-WEAK-FAIL]")            -> Color(0xFFFFB74D)
    line.startsWith("[SYS-STRONG-FAIL]")          -> Color(0xFFE57373)
    line.startsWith("[SYS-BACKUP-TAKEOVER]")      -> Color(0xFF64B5F6)
    line.startsWith("[MUTEX-")                    -> Color(0xFFCE93D8)
    line.startsWith("[MARKET-LIST]")              -> Color(0xFFAED581)
    line.startsWith("[MARKET-SEARCH-RESULT]")     -> Color(0xFF80CBC4)
    line.startsWith("[MARKET-NOTIFICATION]")      -> Color(0xFFFFF176)
    line.startsWith("[SYS-NEIGHBORS]")            -> Color(0xFF90CAF9)
    else                                          -> Color(0xFFE0E0E0)
}
