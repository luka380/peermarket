package io.github.luka380.peermarket.ui.store

import io.github.luka380.peermarket.shared.protocol.ControlRequest
import io.github.luka380.peermarket.shared.protocol.Crash
import io.github.luka380.peermarket.shared.protocol.RunCommand
import io.github.luka380.peermarket.shared.protocol.SetDelay
import io.github.luka380.peermarket.ui.cluster.Entrance

data class Step(val state: State, val effects: List<SideEffect> = emptyList())

/** All decisions of the app, without side effects: the next state, and what has to be done to get there. */
object Reducer {
    private const val MAX_LINES = 2_000
    private const val SEARCH = "search "
    private const val SEARCH_DONE = "[MARKET-SEARCH-DONE]"
    private val bought = Regex("""\[MARKET-BUY-SUCCESS] item_id:(\S+) qty_bought:\d+ remaining_qty:(\d+)""")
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
                        state.copy(attached = intent.node, lines = emptyList(), running = emptyMap(), search = null),
                        listOf(SideEffect.OpenControl(intent.node)),
                    )
                }
            }

            is Intent.Run -> {
                val id = nextId()
                val next =
                    if (intent.command.startsWith(SEARCH) && state.attached != null) {
                        state.copy(search = SearchState(id, intent.command.removePrefix(SEARCH).trim('"')))
                    } else {
                        state
                    }
                send(next, intent.command, RunCommand(id, intent.command))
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

            is Action.ConnectFailed -> {
                if (state.entrance == action.entrance) {
                    Step(State(theme = state.theme), listOf(notice(action.reason)))
                } else {
                    Step(state)
                }
            }

            is Action.LineReceived -> {
                if (action.node == state.attached) Step(withLine(state, action.line)) else Step(state)
            }

            is Action.StatusReceived -> Step(state.copy(nodes = state.nodes + (action.status.self.id to action.status)))

            is Action.CommandStarted -> Step(state.withSearch(action.id, SearchState.Phase.RUNNING))

            is Action.CommandDone -> {
                val command = state.running[action.id]
                val next =
                    state.copy(running = state.running - action.id).withSearch(action.id, SearchState.Phase.DONE)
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
        // An answer to an earlier connection that arrives late says nothing about this one.
        if (state.entrance != action.entrance) return Step(state)
        val next = state.copy(connection = Connection.Open(action.entrance), nodes = action.nodes)
        // The first node is attached right away, so that the window is useful without another click.
        val first = action.nodes.keys.minOrNull()
        return if (state.attached == null && first != null) reduce(next, Intent.Attach(first)) { 0 } else Step(next)
    }

    private fun nodeLost(state: State, action: Action.NodeLost): Step =
        if (action.node == state.attached) {
            Step(
                state.copy(attached = null, nodes = state.nodes - action.node, running = emptyMap(), search = null),
                listOf(notice("${action.node} has ended or does not answer any more. The next node is attached.")),
            )
        } else {
            Step(state)
        }

    private fun withLine(state: State, line: String): State {
        return state.copy(
            lines = (state.lines + line).takeLast(MAX_LINES),
            search = state.search?.let { afterLine(it, line) },
        )
    }

    private fun afterLine(search: SearchState, line: String): SearchState {
        bought.matchEntire(line)?.destructured?.let { (item, remaining) ->
            // Stock only ever falls, so a smaller number is the newer one.
            return search.copy(
                results =
                    search.results.map {
                        if (it.item == item) it.copy(quantity = minOf(it.quantity, remaining.toInt())) else it
                    },
            )
        }
        if (search.phase != SearchState.Phase.RUNNING) return search
        if (line.startsWith(SEARCH_DONE)) return search.copy(phase = SearchState.Phase.DONE)
        val (item, name, quantity, owner) = searchResult.matchEntire(line)?.destructured ?: return search
        return search.copy(results = search.results + SearchResult(item, name, quantity.toInt(), owner))
    }

    private fun State.withSearch(id: Long, phase: SearchState.Phase): State =
        if (search?.id == id) copy(search = search.copy(phase = phase)) else this

    private val State.entrance: Entrance?
        get() =
            when (connection) {
                Connection.None -> null
                is Connection.Opening -> connection.entrance
                is Connection.Open -> connection.entrance
            }

    private fun notice(text: String) = SideEffect.Notify(text)
}
