package io.github.luka380.peermarket.node.failure

import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import io.github.luka380.peermarket.node.log.MarketLogger
import io.github.luka380.peermarket.node.shard.ItemStore
import io.github.luka380.peermarket.node.shard.MembershipUpdater
import io.github.luka380.peermarket.node.shard.Recruiter
import io.github.luka380.peermarket.node.shard.Replication
import io.github.luka380.peermarket.node.shard.ShardMembership
import io.github.luka380.peermarket.node.shard.ShardMembershipStore
import io.github.luka380.peermarket.node.shard.StoredItem
import io.github.luka380.peermarket.node.shard.TakeoverEmitter
import io.github.luka380.peermarket.shared.id.ItemId
import io.github.luka380.peermarket.shared.id.NodeId
import io.github.luka380.peermarket.shared.proto.Envelope
import io.github.luka380.peermarket.shared.proto.FailureFrameType
import io.github.luka380.peermarket.shared.proto.WitnessReplyBody
import io.github.luka380.peermarket.shared.shard.SHARD_COUNT
import io.github.luka380.peermarket.shared.shard.ShardIndex
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.atomic.AtomicLong
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

private class CapturingOutbound : Replication.Outbound {
    val sent = ConcurrentLinkedQueue<Pair<NodeId, Envelope>>()
    override suspend fun send(toNodeId: NodeId, envelope: Envelope) { sent += toNodeId to envelope }
}

class FailureEndToEndIT {

    private val captured = ConcurrentLinkedQueue<String>()
    @BeforeTest fun install() {
        captured.clear()
        MarketLogger.sink = { captured.add(it) }
    }
    @AfterTest fun restore() {
        MarketLogger.sink = ::println
    }

    /**
     * Scenario: 3 nodes A, B, C. A is primary for every shard, B and C are replicas.
     * A has a published item. A dies. B detects A as stale; C is the witness and
     * confirms. B must emit [SYS-WEAK-FAIL], [SYS-STRONG-FAIL], [SYS-BACKUP-TAKEOVER]
     * (in that order with regard to A's failure), then membership reflects A's
     * removal and B is now the primary of A's old shards.
     */
    @Test fun `kill A — B emits weak, strong, takeover and inherits A's items`() = runBlocking {
        val selfB = NodeId("nodeB")
        val deadA = NodeId("nodeA")
        val witnessC = NodeId("nodeC")
        val replicas = 3

        // Set up B's view: initial membership has all three replicas, primary = A.
        val initialMap = (0 until SHARD_COUNT).associate {
            ShardIndex(it) to listOf(deadA, selfB, witnessC)
        }
        val membership = ShardMembershipStore(
            ShardMembership(epoch = 1, lamport = 0, map = initialMap)
        )

        // B's ItemStore — it holds replicas of items owned by A.
        val itemStore = ItemStore()
        itemStore.upsert(StoredItem(ItemId("i1"), "Brz Telefon", 5, deadA, 1, 10))
        itemStore.upsert(StoredItem(ItemId("i2"), "Sporiji Telefon", 3, deadA, 1, 11))

        val takeover = TakeoverEmitter(selfB, itemStore)
        val outbound = CapturingOutbound()

        val clock = AtomicLong(0L)
        val tracker = FailureTracker(clockNanos = clock::get)
        // Both A and C are "seen" at t=0.
        clock.set(0L)
        tracker.recordSeen(deadA)
        tracker.recordSeen(witnessC)

        val strongFailCalled = ConcurrentLinkedQueue<NodeId>()
        val onStrong: suspend (NodeId) -> Unit = { dead ->
            strongFailCalled.add(dead)
            val prev = membership.snapshot()
            val ts = (clock.get() / 1_000_000).coerceAtLeast(1L)
            val next = MembershipUpdater.withoutNode(prev, dead, lamportNow = ts)
            membership.merge(next)
            takeover.emit(prev, next, dead)

            val survivors = listOf(selfB, witnessC)   // peers B knows about
            val refilled = Recruiter.refill(
                snapshot = membership.snapshot(),
                knownNodes = survivors,
                targetReplicas = replicas,
                lamportNow = ts + 1,
            )
            membership.merge(refilled)
        }

        val detector = FailureDetector(
            selfId = selfB,
            tracker = tracker,
            outbound = outbound,
            peers = { listOf(deadA, witnessC) },
            weakFailMs = { 200L },
            strongFailMs = { 600L },
            onStrongFail = onStrong,
            clockNanos = clock::get,
        )

        // ----- Drive the clock -----
        // 250ms after seen: A crosses weak threshold → emit [SYS-WEAK-FAIL] + send WITNESS_REQUEST to C.
        clock.set(250_000_000L)
        detector.tick()

        // Inject a positive witness reply from C.
        detector.handleWitnessReply(
            Envelope(
                type = FailureFrameType.WITNESS_REPLY,
                msgId = "any", from = witnessC.value, to = selfB.value,
                lamport = 1, epoch = 1, ttl = 1,
                body = Json.encodeToJsonElement(
                    WitnessReplyBody.serializer(),
                    WitnessReplyBody(deadA.value, ok = true, staleMs = 250),
                ),
            ),
        )

        // 700ms after original seen: A crosses strong threshold → STRONG-FAIL + takeover.
        clock.set(700_000_000L)
        detector.tick()

        // ----- Assertions -----
        val capturedList = captured.toList()
        val weakIdx   = capturedList.indexOfFirst { it == "[SYS-WEAK-FAIL] node:${deadA.value}" }
        val strongIdx = capturedList.indexOfFirst { it == "[SYS-STRONG-FAIL] node:${deadA.value}" }
        val takeoverIdx = capturedList.indexOfFirst { it.startsWith("[SYS-BACKUP-TAKEOVER] node:${deadA.value}") }

        assertTrue(weakIdx >= 0,     "missing [SYS-WEAK-FAIL]; captured=$capturedList")
        assertTrue(strongIdx > weakIdx, "[SYS-STRONG-FAIL] must come after [SYS-WEAK-FAIL]; captured=$capturedList")
        assertTrue(takeoverIdx > strongIdx, "[SYS-BACKUP-TAKEOVER] must come after [SYS-STRONG-FAIL]; captured=$capturedList")

        // Takeover line includes both items B inherited (B is now primary because B < C lexically).
        val takeoverLine = capturedList[takeoverIdx]
        assertTrue(takeoverLine.contains("i1"), takeoverLine)
        assertTrue(takeoverLine.contains("i2"), takeoverLine)

        // onStrongFail invoked exactly once.
        assertEquals(1, strongFailCalled.size)

        // Membership now lists B (not A) as primary of every shard, and A is gone.
        val now = membership.snapshot()
        for (i in 0 until SHARD_COUNT) {
            val rs = now.replicasOf(ShardIndex(i))
            assertTrue(deadA !in rs, "A still in shard $i: $rs")
            assertEquals(selfB, now.primaryOf(ShardIndex(i)))
        }
    }
}
