package io.github.luka380.peermarket.ui.store

import io.github.luka380.peermarket.shared.protocol.ControlRequest
import io.github.luka380.peermarket.shared.protocol.Crash
import io.github.luka380.peermarket.shared.protocol.RunCommand
import io.github.luka380.peermarket.shared.protocol.SetDelay

data class Step(val state: State, val effects: List<SideEffect> = emptyList())

/** All decisions of the app, without side effects: the next state, and what has to be done to get there. */
object Reducer {
    private const val MAX_LINES = 2_000
    private val searchResult =
        Regex("""\[MARKET-SEARCH-RESULT] item_id:(\S+) name:"([^"]*)" qty:(\d+) owner_id:(\S+)""")

    fun reduce(state: State, intent: Intent, nextId: () -> Long): Step =
        when (intent) {
            is Intent.Connect -> {
                Step(
                    State(connection = Connection.Opening(intent.entrance), theme = state.theme),
                    listOf(SideEffect.StopWatching, SideEffect.Watch(intent.entrance)),
                )
            }

            Intent.Disconnect -> Step(State(theme = state.theme), listOf(SideEffect.StopWatching))

            is Intent.Attach -> {
                if (intent.node == state.attached || intent.node !in state.nodes) {
                    Step(state)
                } else {
                    Step(
                        state.copy(attached = intent.node, lines = emptyList(), running = emptyMap()),
                        listOf(SideEffect.OpenControl(intent.node)),
                    )
                }
            }

            is Intent.Run -> {
                val cleared = if (intent.command.startsWith("search ")) state.copy(results = emptyList()) else state
                send(cleared, intent.command, RunCommand(nextId(), intent.command))
            }

            is Intent.SetDelay -> {
                val request = SetDelay(nextId(), intent.neighbour, intent.milliseconds)
                send(state, "set the delay of ${intent.neighbour}", request)
            }

            Intent.Crash -> send(state, "crash", Crash(nextId()))
            Intent.ClearLines -> Step(state.copy(lines = emptyList()))
            is Intent.ChooseTheme -> Step(state.copy(theme = intent.theme))
        }

    fun reduce(state: State, action: Action): Step =
        when (action) {
            is Action.NodesSeen -> nodesSeen(state, action)
            is Action.ConnectFailed -> Step(State(theme = state.theme), listOf(notice(action.reason)))

            is Action.LineReceived -> {
                if (action.node == state.attached) Step(withLine(state, action.line)) else Step(state)
            }

            is Action.StatusReceived -> Step(state.copy(nodes = state.nodes + (action.status.self.id to action.status)))

            is Action.CommandDone -> {
                val command = state.running[action.id]
                val next = state.copy(running = state.running - action.id)
                Step(next, listOfNotNull(action.error?.let { notice("${command ?: "Command"}: $it") }))
            }

            is Action.NodeLost -> nodeLost(state, action)
        }

    private fun send(state: State, name: String, request: ControlRequest): Step =
        if (state.attached == null) {
            Step(state, listOf(notice("Choose a node first")))
        } else {
            Step(state.copy(running = state.running + (request.id to name)), listOf(SideEffect.Send(request)))
        }

    private fun nodesSeen(state: State, action: Action.NodesSeen): Step {
        val entrance =
            when (val connection = state.connection) {
                Connection.None -> return Step(state)
                is Connection.Opening -> connection.entrance
                is Connection.Open -> connection.entrance
            }
        val next = state.copy(connection = Connection.Open(entrance), nodes = action.nodes)
        // The first node is attached right away, so that the window is useful without another click.
        val first = action.nodes.keys.minOrNull()
        return if (state.attached == null && first != null) reduce(next, Intent.Attach(first)) { 0 } else Step(next)
    }

    private fun nodeLost(state: State, action: Action.NodeLost): Step =
        if (action.node == state.attached) {
            Step(
                state.copy(attached = null, nodes = state.nodes - action.node, running = emptyMap()),
                listOf(notice("${action.node} has ended. The next node is attached.")),
            )
        } else {
            Step(state)
        }

    private fun withLine(state: State, line: String): State {
        val found = searchResult.matchEntire(line)?.destructured
        val results =
            found?.let { (item, name, quantity, owner) ->
                val result = SearchResult(item, name, quantity.toInt(), owner)
                state.results.orEmpty().filter { it.item != item } + result
            }
        return state.copy(lines = (state.lines + line).takeLast(MAX_LINES), results = results ?: state.results)
    }

    private fun notice(text: String) = SideEffect.Notify(text)
}
