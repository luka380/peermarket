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
    private val connected = start.then(Intent.Connect(entrance)).then(Action.NodesSeen(entrance, nodes))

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
        val failed = start.then(Intent.Connect(entrance)).then(Action.ConnectFailed(entrance, "nobody there"))
        assertEquals(Connection.None, failed.state.connection)
        assertEquals(listOf<SideEffect>(SideEffect.Notify("nobody there")), failed.effects)
        assertEquals(
            Connection.None,
            failed.then(Action.NodesSeen(entrance, nodes)).state.connection,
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

    private fun result(item: String, left: Int) =
        Action.LineReceived(a, "[MARKET-SEARCH-RESULT] item_id:$item name:\"Red Bike\" qty:$left owner_id:b")

    private fun done(text: String) =
        Action.LineReceived(a, "[MARKET-SEARCH-DONE] name:\"$text\" results:1 missing_shards:0")

    private val Step.found get() = state.search!!.results.map { it.item to it.quantity }

    @Test
    fun `only the results of the own search are shown, not what others have searched at the node`() {
        val before = connected.then(result("old", 0)).then(done("old"))
        assertNull(before.state.search, "nothing was searched in this window")

        val waiting = before.then(Intent.Run("search \"bike\"")).then(result("other", 1)).then(done("other"))
        assertEquals("bike", waiting.state.search?.text)
        assertEquals(emptyList(), waiting.found)
        val running = waiting.then(Action.CommandStarted(7)).then(result("bike", 5)).then(result("bike-2", 3))
        assertEquals(listOf("bike" to 5, "bike-2" to 3), running.found)
        val finished = running.then(done("bike")).then(Action.CommandDone(7, null)).then(result("later", 1))
        assertEquals(listOf("bike" to 5, "bike-2" to 3), finished.found)
        assertEquals(SearchState.Phase.DONE, finished.state.search?.phase)
        assertNull(finished.then(Intent.Attach(b)).state.search, "another node, another view")
    }

    @Test
    fun `a purchase changes the results of the search`() {
        val searched =
            connected.then(Intent.Run("search bike")).then(Action.CommandStarted(7)).then(result("bike", 5))
                .then(done("bike"))

        fun Step.buy(left: Int) =
            then(Action.LineReceived(a, "[MARKET-BUY-SUCCESS] item_id:bike qty_bought:2 remaining_qty:$left"))
        assertEquals(listOf("bike" to 3), searched.buy(3).found)
        assertEquals(listOf("bike" to 3), searched.buy(3).buy(4).found, "the result of an earlier purchase came late")
    }

    @Test
    fun `late answers to an earlier connection are ignored`() {
        val other = Entrance.Node("no-such-host", 1234)
        val opening = connected.then(Intent.Disconnect).then(Intent.Connect(other))
        val late = opening.then(Action.NodesSeen(entrance, nodes)).then(Action.ConnectFailed(entrance, "late"))
        assertEquals(Connection.Opening(other), late.state.connection)
        assertEquals(emptyMap(), late.state.nodes)
    }

    @Test
    fun `when the attached node ends, another one is attached`() {
        val lost = connected.then(Intent.Run("status")).then(Action.NodeLost(a))
        assertNull(lost.state.attached)
        assertEquals(emptyMap(), lost.state.running, "its answers will never come")
        assertEquals(b, lost.then(Action.NodesSeen(entrance, nodes - a)).state.attached)
        assertEquals(a, connected.then(Action.NodeLost(b)).state.attached)
    }
}
