package io.github.luka380.peermarket.node.failure

import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import io.github.luka380.peermarket.node.shard.Replication
import io.github.luka380.peermarket.shared.id.NodeId
import io.github.luka380.peermarket.shared.proto.Envelope
import io.github.luka380.peermarket.shared.proto.FailureFrameType
import io.github.luka380.peermarket.shared.proto.WitnessReplyBody
import io.github.luka380.peermarket.shared.proto.WitnessRequestBody
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.atomic.AtomicLong
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.test.assertFalse

private class FakeOut : Replication.Outbound {
    val sent = ConcurrentLinkedQueue<Pair<NodeId, Envelope>>()
    override suspend fun send(toNodeId: NodeId, envelope: Envelope) { sent += toNodeId to envelope }
}

class WitnessResponderTest {

    @Test fun `replies ok=true when peer is stale beyond threshold`() = runBlocking {
        val clock = AtomicLong(0L)
        val tracker = FailureTracker(clockNanos = clock::get)
        clock.set(0L); tracker.recordSeen(NodeId("stale"))
        clock.set(10_000_000_000L)   // 10 seconds later
        val out = FakeOut()
        val responder = WitnessResponder(NodeId("self"), tracker, out, weakFailMs = { 4_000L })

        responder.handle(
            Envelope(
                type = FailureFrameType.WITNESS_REQUEST,
                msgId = "W", from = "asker", to = "self",
                lamport = 1, epoch = 0, ttl = 1,
                body = Json.encodeToJsonElement(
                    WitnessRequestBody.serializer(),
                    WitnessRequestBody("stale"),
                ),
            ),
            from = NodeId("asker"),
        )
        assertEquals(1, out.sent.size)
        val (_, env) = out.sent.first()
        assertEquals(FailureFrameType.WITNESS_REPLY, env.type)
        assertEquals("W", env.msgId)
        val reply = Json.decodeFromJsonElement(WitnessReplyBody.serializer(), env.body)
        assertEquals("stale", reply.suspectNodeId)
        assertTrue(reply.ok)
    }

    @Test fun `replies ok=false when peer was seen recently`() = runBlocking {
        val clock = AtomicLong(0L)
        val tracker = FailureTracker(clockNanos = clock::get)
        clock.set(0L); tracker.recordSeen(NodeId("fresh"))
        clock.set(100_000_000L)      // 100ms later
        val out = FakeOut()
        val responder = WitnessResponder(NodeId("self"), tracker, out, weakFailMs = { 4_000L })

        responder.handle(
            Envelope(
                type = FailureFrameType.WITNESS_REQUEST,
                msgId = "W", from = "asker", to = "self",
                lamport = 1, epoch = 0, ttl = 1,
                body = Json.encodeToJsonElement(WitnessRequestBody.serializer(), WitnessRequestBody("fresh")),
            ),
            from = NodeId("asker"),
        )
        val reply = Json.decodeFromJsonElement(WitnessReplyBody.serializer(), out.sent.first().second.body)
        assertFalse(reply.ok)
    }

    @Test fun `replies ok=false when peer is unknown`() = runBlocking {
        val out = FakeOut()
        val responder = WitnessResponder(NodeId("self"), FailureTracker(), out, weakFailMs = { 4_000L })
        responder.handle(
            Envelope(
                type = FailureFrameType.WITNESS_REQUEST,
                msgId = "W", from = "asker", to = "self",
                lamport = 1, epoch = 0, ttl = 1,
                body = Json.encodeToJsonElement(WitnessRequestBody.serializer(), WitnessRequestBody("unknown")),
            ),
            from = NodeId("asker"),
        )
        val reply = Json.decodeFromJsonElement(WitnessReplyBody.serializer(), out.sent.first().second.body)
        assertFalse(reply.ok)
        assertEquals(-1L, reply.staleMs)
    }
}
