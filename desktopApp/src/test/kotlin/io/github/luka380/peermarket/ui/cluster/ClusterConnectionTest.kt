package io.github.luka380.peermarket.ui.cluster

import io.github.luka380.peermarket.ui.store.Action
import io.github.luka380.peermarket.ui.store.SideEffect
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import java.net.InetAddress
import java.net.ServerSocket
import kotlin.test.Test
import kotlin.test.assertEquals

class ClusterConnectionTest {
    /** The port of a frozen process stays open, but nobody answers there. */
    @Test
    fun `a gateway or node that is frozen is given up soon`() =
        ServerSocket(0, 10, InetAddress.getLoopbackAddress()).use { frozen ->
            for (entrance in listOf(
                Entrance.Gateway("127.0.0.1", frozen.localPort),
                Entrance.Node("127.0.0.1", frozen.localPort),
            )) {
                runBlocking {
                    val actions = Channel<Action>(Channel.UNLIMITED)
                    ClusterConnection(this) { actions.trySend(it) }.use { connection ->
                        connection.perform(SideEffect.Watch(entrance))
                        val reason = "No node answers at 127.0.0.1:${frozen.localPort}"
                        assertEquals(Action.ConnectFailed(entrance, reason), withTimeout(12_000) { actions.receive() })
                    }
                }
            }
        }
}
