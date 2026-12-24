package io.github.luka380.peermarket.node.market

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import io.github.luka380.peermarket.node.settings.SettingsController
import io.github.luka380.peermarket.shared.id.ItemId
import io.github.luka380.peermarket.shared.id.NodeId
import java.nio.file.Files
import java.nio.file.Path

/**
 * Command intake. On start it first replays the per-node [inputFile] (the default
 * commands known up front), then keeps reading live stdin so
 * the interactive console still works. Both paths submit to the shared [queue];
 * settings mutations are queued too, while `get` is a direct read.
 */
class CliLoop(
    private val service: CommandService,
    private val settings: SettingsController,
    private val queue: CommandQueue,
    private val scope: CoroutineScope,
    private val inputFile: Path? = null,
    /** Suspends until the node has joined + settled, so file-scripted commands
     *  (esp. `buy`) run against a converged view with item data backfilled. */
    private val awaitReady: suspend () -> Unit = {},
) {
    fun start(): Job = scope.launch {
        // 1) Replay the input file (if any) — commands placed there up front.
        if (inputFile != null) {
            awaitReady()
            withContext(Dispatchers.IO) {
                runCatching {
                    Files.newBufferedReader(inputFile).use { r ->
                        while (true) { val line = r.readLine() ?: break; handle(line) }
                    }
                }
            }
        }
        // 2) Keep reading live stdin so interactive console / shell redirection works.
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
