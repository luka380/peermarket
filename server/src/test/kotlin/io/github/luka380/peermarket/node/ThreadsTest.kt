package io.github.luka380.peermarket.node

import io.github.luka380.peermarket.node.config.Settings
import io.github.luka380.peermarket.node.transport.Connection
import io.github.luka380.peermarket.node.transport.Network
import io.github.luka380.peermarket.shared.NodeId
import io.github.luka380.peermarket.shared.Peer
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Executors
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals

/** The simulation has a single thread, so it cannot notice when a node leaves its own. */
class ThreadsTest {
    private fun withRuntime(test: suspend (NodeRuntime) -> Unit) =
        Executors.newSingleThreadExecutor { Thread(it, "node") }.asCoroutineDispatcher().use { dispatcher ->
            val scope = CoroutineScope(dispatcher + SupervisorJob())
            runBlocking { withTimeout(10_000) { test(NodeRuntime(scope, Random(1), { 0 }, { throw it })) } }
        }

    @Test
    fun `connections from others are served by the thread of the node`() =
        withRuntime { runtime ->
            val threads = CopyOnWriteArrayList<String>()
            val connection =
                object : Connection {
                    override suspend fun send(text: String) = Unit

                    override suspend fun receive(): String? = null.also { threads += Thread.currentThread().name }

                    override fun close() {
                        threads += Thread.currentThread().name
                    }
                }
            val nowhere =
                object : Network {
                    override suspend fun connect(host: String, port: Int): Connection? = null
                }
            val node = MarketNode(Peer(NodeId("a"), "h", 1), Settings(), runtime, nowhere, replicas = 5)
            withContext(Dispatchers.Default) { node.accept(connection) }
            // The name can be followed by that of the coroutine.
            assertEquals(listOf("node", "node"), threads.map { it.substringBefore(' ') })
        }

    @Test
    fun `a repeated action goes on when something it has used was cancelled`() =
        withRuntime { runtime ->
            val third = CompletableDeferred<Unit>()
            var times = 0
            runtime.repeat({ 1 }) {
                if (++times == 3) third.complete(Unit)
                throw CancellationException("the connection, not this action")
            }
            third.await()
        }
}
