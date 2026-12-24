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
    private class Entry(val line: String, val finished: CompletableDeferred<String?>)

    private val queue = Channel<Entry>(QUEUE_SIZE)
    private var unsettled: ItemId? = null

    fun start() {
        runtime.launch { for (entry in queue) entry.finished.complete(execute(entry.line)) }
    }

    /** Waits for its turn, carries out [line], and returns what was wrong with it, or null. */
    suspend fun run(line: String): String? {
        val entry = Entry(line, CompletableDeferred())
        if (queue.trySend(entry).isFailure) return "too many commands are waiting".also { node.log.error(it) }
        return entry.finished.await()
    }

    private suspend fun execute(line: String): String? =
        try {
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
