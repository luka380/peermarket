package io.github.luka380.peermarket.ui.store

import io.github.luka380.peermarket.shared.NodeId
import io.github.luka380.peermarket.shared.protocol.ControlRequest
import io.github.luka380.peermarket.shared.protocol.NodeStatus
import io.github.luka380.peermarket.ui.cluster.Entrance

/** What the person in front of the window wants. */
sealed interface Intent {
    data class Connect(val entrance: Entrance) : Intent

    data object Disconnect : Intent

    data class Attach(val node: NodeId) : Intent

    /** Runs a command at the attached node. */
    data class Run(val command: String) : Intent

    data class SetDelay(val neighbour: NodeId, val milliseconds: Int) : Intent

    data object Crash : Intent

    data object ClearLines : Intent

    data class ChooseTheme(val theme: ThemeChoice) : Intent
}

/** What has happened outside of the window. */
sealed interface Action {
    data class NodesSeen(val entrance: Entrance, val nodes: Map<NodeId, NodeStatus>) : Action

    data class ConnectFailed(val entrance: Entrance, val reason: String) : Action

    data class LineReceived(val node: NodeId, val line: String) : Action

    data class StatusReceived(val status: NodeStatus) : Action

    data class CommandStarted(val id: Long) : Action

    data class CommandDone(val id: Long, val error: String?) : Action

    data class NodeLost(val node: NodeId) : Action
}

/** What the reducer wants to have done outside of the window. */
sealed interface SideEffect {
    data class Watch(val entrance: Entrance) : SideEffect

    data object StopWatching : SideEffect

    data class OpenControl(val node: NodeId) : SideEffect

    data class Send(val request: ControlRequest) : SideEffect

    /** Shows a message for a moment. */
    data class Notify(val text: String) : SideEffect
}
