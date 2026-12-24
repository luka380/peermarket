package io.github.luka380.peermarket.node.failure

import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import io.github.luka380.peermarket.node.log.MarketLogger
import io.github.luka380.peermarket.node.shard.Replication
import io.github.luka380.peermarket.shared.id.NodeId
import io.github.luka380.peermarket.shared.proto.Envelope
import io.github.luka380.peermarket.shared.proto.FailureFrameType
import io.github.luka380.peermarket.shared.proto.WitnessReplyBody
import io.github.luka380.peermarket.shared.proto.WitnessRequestBody
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.atomic.AtomicLong
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

private class FakeDetectorOut : Replication.Outbound {
    val sent = ConcurrentLinkedQueue<Pair<NodeId, Envelope>>()
    override suspend fun send(toNodeId: NodeId, envelope: Envelope) { sent += toNodeId to envelope }
}

class FailureDetectorTest {

    private val captured = mutableListOf<String>()
    @BeforeTest fun install() { MarketLogger.sink = { captured.add(it) } }
    @AfterTest  fun restore() { MarketLogger.sink = ::println; captured.clear() }

    private fun det(
        clock: AtomicLong,
        tracker: FailureTracker,
        peers: List<NodeId>,
        out: FakeDetectorOut,
        onStrong: suspend (NodeId) -> Unit = {},
    ) = FailureDetector(
        selfId = NodeId("self"),
        tracker = tracker,
        outbound = out,
        peers = { peers },
        weakFailMs = { 200L },
        strongFailMs = { 600L },
        onStrongFail = onStrong,
        clockNanos = clock::get,
    )

    @Test fun `healthy peer triggers nothing`() = runBlocking {
        val clock = AtomicLong(0L)
        val tracker = FailureTracker(clockNanos = clock::get)
        clock.set(0L); tracker.recordSeen(NodeId("p"))
        clock.set(50_000_000L) // 50ms — under weakFailMs
        val out = FakeDetectorOut()
        det(clock, tracker, listOf(NodeId("p"), NodeId("witness")), out).tick()
        assertTrue(captured.isEmpty())
        assertTrue(out.sent.isEmpty())
    }

    @Test fun `crossing weak fail emits tag once and sends witness request`() = runBlocking {
        val clock = AtomicLong(0L)
        val tracker = FailureTracker(clockNanos = clock::get)
        clock.set(0L); tracker.recordSeen(NodeId("p"))
        clock.set(250_000_000L)  // 250ms — over weakFailMs (200ms)
        val out = FakeDetectorOut()
        val d = det(clock, tracker, listOf(NodeId("p"), NodeId("w")), out)
        d.tick(); d.tick()        // second tick should NOT emit again (state is WEAK already)
        assertEquals(1, captured.count { it.startsWith("[SYS-WEAK-FAIL]") })
        assertEquals(1, out.sent.size)
        val (to, env) = out.sent.first()
        assertEquals(NodeId("w"), to)
        assertEquals(FailureFrameType.WITNESS_REQUEST, env.type)
        val body = Json.decodeFromJsonElement(WitnessRequestBody.serializer(), env.body)
        assertEquals("p", body.suspectNodeId)
    }

    @Test fun `witness confirm then strong threshold emits strong fail`() = runBlocking {
        val clock = AtomicLong(0L)
        val tracker = FailureTracker(clockNanos = clock::get)
        clock.set(0L); tracker.recordSeen(NodeId("p"))
        clock.set(250_000_000L)
        val out = FakeDetectorOut()
        val died = ConcurrentLinkedQueue<NodeId>()
        val d = det(clock, tracker, listOf(NodeId("p"), NodeId("w")), out) { died.add(it) }

        d.tick()  // enters WEAK, emits [SYS-WEAK-FAIL]
        // Witness says yes
        d.handleWitnessReply(
            Envelope(
                type = FailureFrameType.WITNESS_REPLY,
                msgId = "x", from = "w", to = "self",
                lamport = 1, epoch = 0, ttl = 1,
                body = Json.encodeToJsonElement(
                    WitnessReplyBody.serializer(),
                    WitnessReplyBody("p", ok = true, staleMs = 250),
                ),
            ),
        )
        clock.set(700_000_000L)  // 700ms — past strongFailMs (600ms)
        d.tick()

        assertTrue(captured.any { it.startsWith("[SYS-STRONG-FAIL] node:p") }, "captured=$captured")
        assertEquals(1, died.size)
        assertEquals(NodeId("p"), died.first())
    }

    @Test fun `recordSeen resets state — recovered peer does not strongly-fail without re-witness`() = runBlocking {
        val clock = AtomicLong(0L)
        val tracker = FailureTracker(clockNanos = clock::get)
        clock.set(0L); tracker.recordSeen(NodeId("p"))
        clock.set(250_000_000L)
        val out = FakeDetectorOut()
        val d = det(clock, tracker, listOf(NodeId("p"), NodeId("w")), out)
        d.tick()  // WEAK + [SYS-WEAK-FAIL] #1
        // Peer recovers — fresh PONG.
        clock.set(260_000_000L); d.recordSeen(NodeId("p"))
        // After 640ms of fresh staleness, the detector enters WEAK again — that's the
        // expected behavior (each new failure window is its own event). What MUST NOT
        // happen is escalation to STRONG without a witness confirmation in between.
        clock.set(900_000_000L); d.tick()
        assertTrue(captured.none { it.startsWith("[SYS-STRONG-FAIL]") }, "captured=$captured")
    }

    @Test fun `weak phase re-issues witness when no reply arrives`() = runBlocking {
        val clock = AtomicLong(0L)
        val tracker = FailureTracker(clockNanos = clock::get)
        clock.set(0L); tracker.recordSeen(NodeId("p"))
        clock.set(250_000_000L)
        val out = FakeDetectorOut()
        val d = det(clock, tracker, listOf(NodeId("p"), NodeId("w")), out)
        d.tick()                                  // first WITNESS_REQUEST
        clock.set(500_000_000L); d.tick()         // 250ms later in WEAK — re-issue
        assertEquals(2, out.sent.size, "expected 2 witness requests after re-arming, got ${out.sent.size}")
    }
}
