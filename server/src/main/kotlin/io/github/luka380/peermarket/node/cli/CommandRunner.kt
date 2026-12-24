package io.github.luka380.peermarket.node.cli

import io.github.luka380.peermarket.node.MarketNode
import io.github.luka380.peermarket.node.NodeRuntime
import io.github.luka380.peermarket.node.config.ConfigError
import io.github.luka380.peermarket.shared.ItemId
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

/**
 * Carries out the commands of a node one after the other, no matter whether they were typed, read from a file or sent
 * by the desktop app. So the lines they print do not mix.
 */
class CommandRunner(private val node: MarketNode, private val runtime: NodeRuntime, private val onStop: () -> Unit) {
    private class Entry(val line: String, val onStart: () -> Unit, val finished: CompletableDeferred<String?>)

    private val queue = Channel<Entry>(QUEUE_SIZE)
    private var unsettled: ItemId? = null
    private var stopped = false
    private var waiting = false

    fun start() {
        runtime.launch {
            for (entry in queue) {
                entry.onStart()
                entry.finished.complete(execute(entry.line))
            }
        }
    }

    /**
     * Waits for its turn, carries out [line], and returns what was wrong with it, or null. If the node has not joined a
     * network yet, or too many commands are waiting already, a [patient] one waits for that too, and others are refused.
     */
    suspend fun run(line: String, patient: Boolean = false, onStart: () -> Unit = {}): String? {
        if (!node.joined && needsNetwork(line)) {
            if (!patient) return "this node has not joined a network yet".also { node.log.error(it) }
            // It does not wait in the queue, where it would be in the way of commands that work already.
            if (!waiting) node.log.node("waiting until this node has joined a network")
            waiting = true
            node.awaitJoined()
        }
        val entry = Entry(line, onStart, CompletableDeferred())
        if (patient) {
            queue.send(entry)
        } else if (queue.trySend(entry).isFailure) {
            return "too many commands are waiting".also { node.log.error(it) }
        }
        return entry.finished.await()
    }

    private fun needsNetwork(line: String): Boolean =
        try {
            Command.parse(line).needsNetwork
        } catch (_: CommandError) {
            false
        }

    private suspend fun execute(line: String): String? =
        try {
            if (stopped) throw CommandError("this node has stopped, so it no longer carries out: $line")
            execute(Command.parse(line))
            null
        } catch (e: CommandError) {
            e.message.also { node.log.error("$it") }
        } catch (e: ConfigError) {
            e.message.also { node.log.error("$it") }
        } catch (e: Exception) {
            currentCoroutineContext().ensureActive()
            runtime.onError(e)
            "the command failed because of a mistake in the program"
        }

    private suspend fun execute(command: Command) {
        when (command) {
            is Command.ListItem -> {
                untilKnown { onUnknown -> node.market.list(command.item, command.name, command.quantity, onUnknown) }
            }

            is Command.Buy -> {
                unsettled?.let { throw CommandError("the result of the purchase of $it is still unknown") }
                untilKnown { onUnknown ->
                    node.market.buy(command.item, command.quantity) {
                        unsettled = command.item
                        onUnknown()
                    }
                    unsettled = null
                }
            }

            is Command.Search -> node.search.search(command.text)
            is Command.Subscribe -> node.subscriptions.subscribe(command.address)

            is Command.Unsubscribe -> {
                if (!node.subscriptions.unsubscribe(command.address)) throw CommandError("not subscribed")
            }

            is Command.Get -> {
                val all = node.settings.all()
                val shown = if (command.key == null) all else all.filterKeys { it == command.key }
                if (shown.isEmpty()) throw CommandError("there is no setting ${command.key}")
                shown.forEach { (key, value) -> node.log.node("$key=$value") }
            }

            is Command.Set -> {
                node.settings.set(command.key, command.value)
                node.log.node("${command.key}=${node.settings.all()[command.key]}")
            }

            Command.Status -> node.printStatus()
            Command.Help -> Command.HELP.lines().forEach(node.log::print)

            Command.Stop -> {
                stopped = true
                node.leave()
                onStop()
            }
        }
    }

    /** Runs [action], but lets the next command go on as soon as it turns out that the result will take longer. */
    private suspend fun untilKnown(action: suspend (onUnknown: () -> Unit) -> Unit) {
        val goOn = CompletableDeferred<Unit>()
        val job = runtime.launch { action { goOn.complete(Unit) } }
        job.invokeOnCompletion { goOn.complete(Unit) }
        goOn.await()
    }

    private companion object {
        const val QUEUE_SIZE = 1_000
    }
}
