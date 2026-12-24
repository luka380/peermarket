package io.github.luka380.peermarket.ui.store

import io.github.luka380.peermarket.shared.NodeId
import io.github.luka380.peermarket.shared.protocol.NodeStatus
import io.github.luka380.peermarket.ui.cluster.Entrance

/** Everything the window shows. */
data class State(
    val connection: Connection = Connection.None,
    /** All nodes that could be reached in the last round. */
    val nodes: Map<NodeId, NodeStatus> = emptyMap(),
    /** The node that carries out the commands and whose lines are shown. */
    val attached: NodeId? = null,
    val lines: List<String> = emptyList(),
    /** The latest search at the attached node, null before the first one. */
    val search: SearchState? = null,
    /** Commands without an answer so far, by request id. */
    val running: Map<Long, String> = emptyMap(),
    val theme: ThemeChoice = ThemeChoice.SYSTEM,
) {
    val attachedNode: NodeStatus? get() = attached?.let(nodes::get)
}

sealed interface Connection {
    data object None : Connection

    data class Opening(val entrance: Entrance) : Connection

    data class Open(val entrance: Entrance) : Connection
}

/** A search that was started in this window. Others may search at the same node, so its id tells them apart. */
data class SearchState(
    val id: Long,
    val text: String,
    val phase: Phase = Phase.WAITING,
    val results: List<SearchResult> = emptyList(),
) {
    /** Results only count while the node carries out this very search. */
    enum class Phase { WAITING, RUNNING, DONE }
}

data class SearchResult(val item: String, val name: String, val quantity: Int, val owner: String)

enum class ThemeChoice(val label: String) { SYSTEM("System"), LIGHT("Light"), DARK("Dark") }
