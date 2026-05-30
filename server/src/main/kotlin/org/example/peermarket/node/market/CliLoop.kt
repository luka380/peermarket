package org.example.peermarket.node.market

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.example.peermarket.node.settings.SettingsController
import org.example.peermarket.shared.id.ItemId
import org.example.peermarket.shared.id.NodeId

/**
 * Reads stdin (console / file redirect) line-by-line on the IO dispatcher and
 * submits parsed commands to the shared [queue]. Settings mutations are queued
 * too (so they serialize with commands); `get` is a direct read.
 */
class CliLoop(
    private val service: CommandService,
    private val settings: SettingsController,
    private val queue: CommandQueue,
    private val scope: CoroutineScope,
) {
    fun start(): Job = scope.launch {
        val reader = withContext(Dispatchers.IO) { System.`in`.bufferedReader() }
        while (true) {
            val line = withContext(Dispatchers.IO) { reader.readLine() } ?: break
            handle(line)
        }
    }

    private fun handle(line: String) {
        when (val cmd = CommandParser.parse(line)) {
            is Command.ListItem  -> queue.submit { service.listItem(cmd.name, cmd.qty, cmd.itemId) }
            is Command.Search    -> queue.submit { service.search(cmd.name) }
            is Command.Subscribe -> queue.submit { service.subscribe(NodeId("${cmd.host}:${cmd.port}")) }
            is Command.Buy       -> queue.submit { service.buy(ItemId(cmd.itemId), cmd.qty) }
            is Command.Set       -> queue.submit { settings.set(cmd.key, cmd.value) }
            is Command.Get       -> settings.get(cmd.key)
            is Command.Stop      -> queue.submit { service.stop() }
            is Command.Unknown   -> System.err.println("[NODE-BOOT] bad input: ${cmd.reason}")
        }
    }
}
