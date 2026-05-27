package org.example.peermarket.node.market

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.example.peermarket.shared.id.NodeId

/**
 * Reads stdin line-by-line and dispatches parsed commands to [service].
 * Buy is intentionally a stub here.
 */
class CliLoop(
    private val service: CommandService,
    private val scope: CoroutineScope,
) {
    fun start(): Job = scope.launch {
        val reader = withContext(Dispatchers.IO) { System.`in`.bufferedReader() }
        while (true) {
            val line = withContext(Dispatchers.IO) { reader.readLine() } ?: break
            handle(line)
        }
    }

    private suspend fun handle(line: String) {
        when (val cmd = CommandParser.parse(line)) {
            is Command.ListItem  -> service.listItem(cmd.name, cmd.qty)
            is Command.Search    -> service.search(cmd.name)
            is Command.Subscribe -> service.subscribe(NodeId("${cmd.host}:${cmd.port}"))
            is Command.Buy       -> service.buy(org.example.peermarket.shared.id.ItemId(cmd.itemId), cmd.qty)
            is Command.Stop      -> service.stop()
            is Command.Unknown   -> System.err.println("[NODE-BOOT] bad input: ${cmd.reason}")
        }
    }
}
