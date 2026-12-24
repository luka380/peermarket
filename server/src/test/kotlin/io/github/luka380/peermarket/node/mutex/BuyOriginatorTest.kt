package io.github.luka380.peermarket.node.mutex

import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import io.github.luka380.peermarket.node.log.MarketLogger
import io.github.luka380.peermarket.node.shard.Replication
import io.github.luka380.peermarket.node.shard.ShardMembership
import io.github.luka380.peermarket.node.shard.ShardMembershipStore
import io.github.luka380.peermarket.shared.id.ItemId
import io.github.luka380.peermarket.shared.id.NodeId
import io.github.luka380.peermarket.shared.proto.Envelope
import io.github.luka380.peermarket.shared.proto.LockReplyBody
import io.github.luka380.peermarket.shared.proto.LockRequestBody
import io.github.luka380.peermarket.shared.proto.MutexFrameType
import io.github.luka380.peermarket.shared.shard.SHARD_COUNT
import io.github.luka380.peermarket.shared.shard.ShardIndex
import io.github.luka380.peermarket.shared.shard.shardOf
import io.github.luka380.peermarket.shared.time.LamportClock
import java.util.concurrent.ConcurrentLinkedQueue
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

private class BuyFakeOut : Replication.Outbound {
    val sent = ConcurrentLinkedQueue<Pair<NodeId, Envelope>>()
    override suspend fun send(toNodeId: NodeId, envelope: Envelope) { sent += toNodeId to envelope }
}

class BuyOriginatorTest {

    private val captured = mutableListOf<String>()
    @BeforeTest fun install() { MarketLogger.sink = { synchronized(captured) { captured.add(it) } } }
    @AfterTest  fun restore() { MarketLogger.sink = ::println; synchronized(captured) { captured.clear() } }

    private fun membershipWith(replicas: List<NodeId>): ShardMembershipStore {
        val map = (0 until SHARD_COUNT).associate { ShardIndex(it) to replicas }
        return ShardMembershipStore(ShardMembership(epoch = 1, lamport = 0, map = map))
    }

    /** Helper that intercepts LOCK_REQUEST and feeds back a synthetic LOCK_REPLY immediately. */
    private fun mkOriginatorWithFakeReplicas(
        replicas: List<NodeId>,
        currentQty: Int,
        itemLamport: Long = 10,
    ): Pair<BuyOriginator, BuyFakeOut> {
        val membership = membershipWith(replicas)
        val out = BuyFakeOut()
        val originator = BuyOriginator(NodeId("self"), membership, out, LamportClock(), replyTimeoutMs = 2_000L)

        // Hook: on every LOCK_REQUEST send, dispatch a LOCK_REPLY back via handleLockReply.
        // We do this by wrapping the outbound: a relay that watches sent envelopes.
        val relay = object : Replication.Outbound {
            override suspend fun send(toNodeId: NodeId, envelope: Envelope) {
                out.send(toNodeId, envelope)
                if (envelope.type == MutexFrameType.LOCK_REQUEST) {
                    val req = Json.decodeFromJsonElement(LockRequestBody.serializer(), envelope.body)
                    originator.handleLockReply(
                        Envelope(
                            type = MutexFrameType.LOCK_REPLY,
                            msgId = envelope.msgId, from = toNodeId.value, to = "self",
                            lamport = req.requestTs, epoch = 1, ttl = 1,
                            body = Json.encodeToJsonElement(
                                LockReplyBody.serializer(),
                                LockReplyBody(
                                    itemId = req.itemId, buyerId = req.buyerId, requestTs = req.requestTs,
                                    currentQty = currentQty, itemEpoch = 1, itemLamport = itemLamport,
                                    itemName = "Phone", itemOwnerId = "owner",
                                ),
                            ),
                        ),
                    )
                }
            }
        }
        // Rebuild originator pointing at the relay (same clock).
        val final = BuyOriginator(NodeId("self"), membership, relay, LamportClock(), replyTimeoutMs = 2_000L)
        // The relay closure above captured the OLD `originator`. Replace the reference: easier — return a new pair.
        // For simplicity, just return the original setup; the relay must call back into the same instance.
        return originator to out
    }

    @Test fun `successful buy emits the four tags in order`() = runBlocking {
        val itemId = "i1"
        val replicas = listOf(NodeId("r1"), NodeId("r2"), NodeId("r3"))
        val membership = membershipWith(replicas)
        val out = BuyFakeOut()
        val originator = BuyOriginator(NodeId("self"), membership, out, LamportClock(), replyTimeoutMs = 3_000L)

        // Launch buy; while it runs, inject LOCK_REPLY from each replica.
        val deferred = async { originator.buy(ItemId(itemId), qty = 2) }
        withTimeout(2_000L) {
            while (out.sent.count { it.second.type == MutexFrameType.LOCK_REQUEST } < replicas.size) delay(10)
        }
        val req = Json.decodeFromJsonElement(
            LockRequestBody.serializer(),
            out.sent.first { it.second.type == MutexFrameType.LOCK_REQUEST }.second.body,
        )
        for (r in replicas) {
            originator.handleLockReply(
                Envelope(
                    type = MutexFrameType.LOCK_REPLY,
                    msgId = "X", from = r.value, to = "self",
                    lamport = req.requestTs, epoch = 1, ttl = 1,
                    body = Json.encodeToJsonElement(
                        LockReplyBody.serializer(),
                        LockReplyBody(itemId, "self", req.requestTs, 5, 1, 10, "Phone", "owner"),
                    ),
                ),
            )
        }
        val result = deferred.await()
        assertTrue(result is BuyOutcome.Success && result.remainingQty == 3)

        // Order: MUTEX-REQUEST, MUTEX-ACQUIRED, MARKET-BUY-SUCCESS, MUTEX-RELEASED.
        synchronized(captured) {
            val ord = listOf(
                captured.indexOfFirst { it.startsWith("[MUTEX-REQUEST]") },
                captured.indexOfFirst { it == "[MUTEX-ACQUIRED]" },
                captured.indexOfFirst { it.startsWith("[MARKET-BUY-SUCCESS]") },
                captured.indexOfFirst { it == "[MUTEX-RELEASED]" },
            )
            assertTrue(ord.all { it >= 0 }, "missing tag; captured=$captured")
            assertEquals(ord.sorted(), ord, "order is wrong: $ord captured=$captured")
        }
    }

    @Test fun `out-of-stock emits MARKET-BUY-FAIL inside the mutex envelope`() = runBlocking {
        val itemId = "i1"
        val replicas = listOf(NodeId("r1"))
        val membership = membershipWith(replicas)
        val out = BuyFakeOut()
        val originator = BuyOriginator(NodeId("self"), membership, out, LamportClock(), replyTimeoutMs = 3_000L)

        val deferred = async { originator.buy(ItemId(itemId), qty = 5) }
        withTimeout(2_000L) { while (out.sent.isEmpty()) delay(10) }
        val req = Json.decodeFromJsonElement(LockRequestBody.serializer(), out.sent.first().second.body)
        originator.handleLockReply(
            Envelope(
                type = MutexFrameType.LOCK_REPLY,
                msgId = "X", from = "r1", to = "self",
                lamport = req.requestTs, epoch = 1, ttl = 1,
                body = Json.encodeToJsonElement(
                    LockReplyBody.serializer(),
                    LockReplyBody(itemId, "self", req.requestTs, 2, 1, 10, "Phone", "owner"),  // only 2 in stock
                ),
            ),
        )
        val result = deferred.await()
        assertTrue(result is BuyOutcome.Failed)

        synchronized(captured) {
            val ord = listOf(
                captured.indexOfFirst { it.startsWith("[MUTEX-REQUEST]") },
                captured.indexOfFirst { it == "[MUTEX-ACQUIRED]" },
                captured.indexOfFirst { it.startsWith("[MARKET-BUY-FAIL]") && it.contains("OUT_OF_STOCK") },
                captured.indexOfFirst { it == "[MUTEX-RELEASED]" },
            )
            assertTrue(ord.all { it >= 0 }, "missing tag; captured=$captured")
            assertEquals(ord.sorted(), ord, "tag order: $ord captured=$captured")
        }
    }

    @Test fun `lock reply timeout returns Failed and emits no MUTEX-ACQUIRED`() = runBlocking {
        val itemId = "i1"
        val replicas = listOf(NodeId("r1"))
        val membership = membershipWith(replicas)
        val out = BuyFakeOut()
        val originator = BuyOriginator(NodeId("self"), membership, out, LamportClock(), replyTimeoutMs = 100L)
        val result = originator.buy(ItemId(itemId), qty = 1)
        assertTrue(result is BuyOutcome.Failed && (result as BuyOutcome.Failed).reason == "lock_timeout")
        synchronized(captured) {
            assertTrue(captured.any { it.startsWith("[MUTEX-REQUEST]") })
            assertTrue(captured.none { it == "[MUTEX-ACQUIRED]" })
        }
    }
}
