package io.github.luka380.peermarket.node

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlin.random.Random

/**
 * Where a node gets its threads, time and randomness from. The [scope] runs one thing at a time, so the state of a node
 * needs no locks, and tests can replace all three to replay a whole cluster from a seed.
 */
class NodeRuntime(
    val scope: CoroutineScope,
    val random: Random,
    /** Milliseconds that only ever increase. Not the time of day. */
    val now: () -> Long,
    /** Told about mistakes in the program. The node goes on, because the others can do without one lost step. */
    val onError: (Throwable) -> Unit,
) {
    fun launch(block: suspend CoroutineScope.() -> Unit): Job = scope.launch(block = block)

    /** Runs [action] again and again, with a pause of about [period] milliseconds in between. */
    fun repeat(period: () -> Long, action: suspend () -> Unit): Job =
        launch {
            while (isActive) {
                try {
                    action()
                } catch (_: CancellationException) {
                    // If something else was cancelled, such as a connection, only this one round is lost.
                    ensureActive()
                } catch (e: Exception) {
                    onError(e)
                }
                val pause = period()
                // Nodes that were started together should not all speak at the same moment.
                delay(pause - pause / 8 + random.nextLong(pause / 4 + 1))
            }
        }
}
