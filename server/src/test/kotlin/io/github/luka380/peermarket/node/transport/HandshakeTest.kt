package io.github.luka380.peermarket.node.transport

import io.github.luka380.peermarket.shared.NodeId
import io.github.luka380.peermarket.shared.Peer
import io.github.luka380.peermarket.shared.protocol.Hello
import io.github.luka380.peermarket.shared.protocol.Wire
import kotlinx.coroutines.async
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class HandshakeTest {
    private class Pipe(private val into: Channel<String>, private val from: Channel<String>) : Connection {
        override suspend fun send(text: String) = into.send(text)

        override suspend fun receive(): String? = from.receiveCatching().getOrNull()

        override fun close() {
            into.close()
        }
    }

    private fun pipes(): Pair<Connection, Connection> {
        val a = Channel<String>(Channel.UNLIMITED)
        val b = Channel<String>(Channel.UNLIMITED)
        return Pipe(a, b) to Pipe(b, a)
    }

    private fun peer(name: String) = Peer(NodeId(name), "10.0.0.1", 7001)

    private fun greet(
        callerKey: String? = null,
        answeringKey: String? = null,
        callerNetwork: String? = "net",
        answeringNetwork: String? = "net",
        answeringName: String = "b",
        check: (Handshake.Result, Handshake.Result) -> Unit,
    ) = runTest {
        val (here, there) = pipes()
        val answer = async { Handshake(peer(answeringName), answeringKey) { answeringNetwork }.answer(there) }
        val call = Handshake(peer("a"), callerKey) { callerNetwork }.call(here)
        check(call, answer.await())
    }

    private fun assertFailed(reason: String, result: Handshake.Result) =
        assertEquals(reason, assertIs<Handshake.Result.Failed>(result).reason)

    @Test
    fun `two nodes with the same key get to know each other`() =
        greet("k".repeat(16), "k".repeat(16), callerNetwork = null) { call, answer ->
            assertIs<Handshake.Result.Accepted>(call)
            assertIs<Handshake.Result.Accepted>(answer)
            assertEquals(NodeId("b"), call.peer.id)
            assertEquals("net", call.network)
            assertEquals(NodeId("a"), answer.peer.id)
            val sealed = assertNotNull(call.frames).seal("text")
            assertEquals("text", assertNotNull(answer.frames).open(sealed))
        }

    @Test
    fun `nobody gets in without the key`() {
        val right = "k".repeat(16)
        greet("x".repeat(16), right) { call, answer ->
            assertFailed("wrong cluster key", call)
            assertFailed("no answer", answer)
        }
        greet(null, right) { call, answer ->
            assertFailed("the cluster key is missing here (CLUSTER_KEY)", call)
            assertFailed("no answer", answer)
        }
        greet(right, null) { call, _ -> assertFailed("wrong cluster key", call) }
    }

    @Test
    fun `networks do not mix and a node does not call itself`() {
        greet(answeringNetwork = "other") { call, answer ->
            assertFailed("belongs to another network", call)
            assertFailed("belongs to another network", answer)
        }
        greet(answeringName = "a") { call, _ -> assertFailed("this is the node itself", call) }
    }

    @Test
    fun `a stranger that says nonsense or nothing is given up`() =
        runTest {
            suspend fun answerTo(first: String?): Handshake.Result {
                val (here, there) = pipes()
                first?.let { here.send(it) }
                return Handshake(peer("b"), null) { "net" }.answer(there)
            }
            assertFailed("no answer", answerTo(null))
            assertIs<Handshake.Result.Failed>(answerTo("GET / HTTP/1.1"))
            assertFailed("speaks another version", answerTo(Wire.encode(Hello(1, peer("a"), null, "n", false))))
            val nowhere = peer("a").copy(host = "x y")
            assertFailed("invalid address", answerTo(Wire.encode(Hello(Wire.VERSION, nowhere, null, "n", false))))
        }

    @Test
    fun `frames cannot be changed, repeated, reordered or sent back`() {
        val key = "secret".toByteArray()

        fun receiver() = FrameSeal(key, caller = false)
        val sender = FrameSeal(key, caller = true)
        val first = sender.seal("first")
        val second = sender.seal("second")
        with(receiver()) {
            assertEquals("first", open(first))
            assertNull(open(first), "repeated")
        }
        assertNull(receiver().open(second), "reordered")
        assertNull(receiver().open(first.dropLast(1) + "x"), "changed")
        assertNull(receiver().open("short"))
        assertNull(FrameSeal(key, caller = true).open(first), "sent back")
        assertNull(FrameSeal("other".toByteArray(), caller = false).open(first), "another key")
    }
}
