package io.github.luka380.peermarket.ui.store

import io.github.luka380.peermarket.shared.NodeId
import io.github.luka380.peermarket.shared.Peer
import io.github.luka380.peermarket.shared.protocol.NodeStatus
import io.github.luka380.peermarket.shared.protocol.RunCommand
import io.github.luka380.peermarket.ui.cluster.Entrance
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull

class ReducerTest {
    private val entrance = Entrance.Gateway("127.0.0.1", 7700)
    private val a = NodeId("a")
    private val b = NodeId("b")
    private val nodes = listOf(a, b).associateWith(::status)

    private fun status(id: NodeId) =
        NodeStatus(Peer(id, "h", 1), true, emptyList(), emptyList(), null, null, 0, 0, emptyList(), emptyMap())

    private fun Step.then(intent: Intent) = Reducer.reduce(state, intent) { 7 }

    private fun Step.then(action: Action) = Reducer.reduce(state, action)

    private val start = Step(State(theme = ThemeChoice.DARK))
    private val connected = start.then(Intent.Connect(entrance)).then(Action.NodesSeen(nodes))

    @Test
    fun `connecting attaches the first node`() {
        val opening = start.then(Intent.Connect(entrance))
        assertEquals(listOf(SideEffect.StopWatching, SideEffect.Watch(entrance)), opening.effects)
        assertEquals(Connection.Open(entrance), connected.state.connection)
        assertEquals(a, connected.state.attached)
        assertEquals(listOf<SideEffect>(SideEffect.OpenControl(a)), connected.effects)
        assertEquals(ThemeChoice.DARK, connected.state.theme)
    }

    @Test
    fun `a failed connection is explained`() {
        val failed = start.then(Intent.Connect(entrance)).then(Action.ConnectFailed("nobody there"))
        assertEquals(Connection.None, failed.state.connection)
        assertEquals(listOf<SideEffect>(SideEffect.Notify("nobody there")), failed.effects)
        assertEquals(
            Connection.None,
            failed.then(Action.NodesSeen(nodes)).state.connection,
            "a late answer changes nothing",
        )
    }

    @Test
    fun `commands are sent once and end with their answer`() {
        val running = connected.then(Intent.Run("buy bike 0"))
        assertEquals(listOf<SideEffect>(SideEffect.Send(RunCommand(7, "buy bike 0"))), running.effects)
        assertEquals(mapOf(7L to "buy bike 0"), running.state.running)
        val done = running.then(Action.CommandDone(7, "a quantity is a number"))
        assertEquals(emptyMap(), done.state.running)
        assertEquals(listOf<SideEffect>(SideEffect.Notify("buy bike 0: a quantity is a number")), done.effects)
        assertIs<SideEffect.Notify>(start.then(Intent.Run("status")).effects.single(), "no node is attached")
    }

    @Test
    fun `search results are read from the lines of the attached node`() {
        val line = "[MARKET-SEARCH-RESULT] item_id:bike name:\"Red Bike\" qty:5 owner_id:b"
        val searched = connected.then(Intent.Run("search bike"))
        assertEquals(emptyList(), searched.state.results)
        val found = searched.then(
            Action.LineReceived(a, line),
        ).then(Action.LineReceived(b, line.replace("bike", "boat")))
        assertEquals(listOf(SearchResult("bike", "Red Bike", 5, "b")), found.state.results)
        assertEquals(listOf(line), found.state.lines)
    }

    @Test
    fun `when the attached node ends, another one is attached`() {
        val lost = connected.then(Intent.Run("status")).then(Action.NodeLost(a))
        assertNull(lost.state.attached)
        assertEquals(emptyMap(), lost.state.running, "its answers will never come")
        assertEquals(b, lost.then(Action.NodesSeen(nodes - a)).state.attached)
        assertEquals(a, connected.then(Action.NodeLost(b)).state.attached)
    }
}
