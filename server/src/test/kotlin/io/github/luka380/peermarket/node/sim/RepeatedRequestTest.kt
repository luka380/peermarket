package io.github.luka380.peermarket.node.sim

import io.github.luka380.peermarket.node.transport.Handshake
import io.github.luka380.peermarket.shared.NodeId
import io.github.luka380.peermarket.shared.Peer
import io.github.luka380.peermarket.shared.Ring
import io.github.luka380.peermarket.shared.protocol.Envelope
import io.github.luka380.peermarket.shared.protocol.Wire
import io.github.luka380.peermarket.shared.protocol.WitnessRequest
import kotlinx.coroutines.delay
import kotlin.test.Test
import kotlin.test.assertEquals

/** Requests are repeated every second until there is an answer. That must not make the work grow. */
class RepeatedRequestTest {
    @Test
    fun `a request that arrives again while it is worked on is not worked on twice`() =
        simulate {
            val node = start(1).single()
            val self = Peer(NodeId("asking"), "sim", 1234)
            val connection = network.Host(1234, {}, node.runtime.scope).connect("sim", node.port)!!
            Handshake(self, null) { null }.call(connection)

            // Finding out that nobody is at this address takes three seconds.
            val request = WitnessRequest(Peer(NodeId("lost"), "sim", 4321))
            val envelope = Envelope(7, self.id, node.id, Ring.keyOf(node.id.value), 1, request)
            repeat(3) {
                connection.send(Wire.encode(envelope))
                delay(900)
            }
            settle(10_000)
            assertEquals(1, network.attempts.count { it == 4321 })

            // Afterwards it is a new question, because the answer may have been lost.
            connection.send(Wire.encode(envelope))
            settle(10_000)
            assertEquals(2, network.attempts.count { it == 4321 })
        }
}
