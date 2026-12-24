package io.github.luka380.peermarket.node.mutex

import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import io.github.luka380.peermarket.node.log.MarketLogger
import io.github.luka380.peermarket.node.shard.ItemStore
import io.github.luka380.peermarket.node.shard.Replication
import io.github.luka380.peermarket.node.shard.ShardMembership
import io.github.luka380.peermarket.node.shard.ShardMembershipStore
import io.github.luka380.peermarket.node.shard.StoredItem
import io.github.luka380.peermarket.shared.id.ItemId
import io.github.luka380.peermarket.shared.id.NodeId
import io.github.luka380.peermarket.shared.proto.Envelope
import io.github.luka380.peermarket.shared.proto.MutexFrameType
import io.github.luka380.peermarket.shared.shard.SHARD_COUNT
import io.github.luka380.peermarket.shared.shard.ShardIndex
import io.github.luka380.peermarket.shared.time.LamportClock
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Concurrent buy IT: 2 buyers, 3 replicas (which also act as the storage for one item).
 * One central [Router] delivers envelopes to whichever component owns the target nodeId.
 * Mimics a small distributed system without real sockets.
 */
class ConcurrentBuyIT {

    private val captured = CopyOnWriteArrayList<String>()
    @BeforeTest fun install() {
        captured.clear()
        MarketLogger.sink = { captured.add(it) }
    }
    @AfterTest fun restore() { MarketLogger.sink = ::println }

    @Test fun `two concurrent buys against qty=3 — exactly one succeeds, stock never negative`() = runBlocking {
        val buyerA = NodeId("buyerA")
        val buyerB = NodeId("buyerB")
        val r1 = NodeId("r1"); val r2 = NodeId("r2"); val r3 = NodeId("r3")
        val replicas = listOf(r1, r2, r3)

        val storeR1 = ItemStore()
        val storeR2 = ItemStore()
        val storeR3 = ItemStore()
        val itemId = ItemId("00000000-0000-7000-8000-000000000777")
        val initial = StoredItem(itemId, "Phone", 3, NodeId("owner"), epoch = 1, lamport = 10)
        storeR1.upsert(initial); storeR2.upsert(initial); storeR3.upsert(initial)

        // Single shared router: maps NodeId -> handler. Each handler is an async-friendly receiver.
        // We wire it up below after creating the components.
        val handlers = mutableMapOf<NodeId, suspend (Envelope, NodeId) -> Unit>()

        val routerOutbound = object : Replication.Outbound {
            override suspend fun send(toNodeId: NodeId, envelope: Envelope) {
                val handler = handlers[toNodeId] ?: return
                // We don't know the sender from the envelope, but the receiver only uses `from = NodeId(env.from)`.
                handler(envelope, NodeId(envelope.from))
            }
        }

        val membershipMap = (0 until SHARD_COUNT).associate { ShardIndex(it) to replicas }
        val membership = ShardMembershipStore(ShardMembership(epoch = 1, lamport = 0, map = membershipMap))

        val respR1 = LockResponder(r1, storeR1, routerOutbound)
        val respR2 = LockResponder(r2, storeR2, routerOutbound)
        val respR3 = LockResponder(r3, storeR3, routerOutbound)

        val origA = BuyOriginator(buyerA, membership, routerOutbound, LamportClock(), replyTimeoutMs = 10_000L)
        val origB = BuyOriginator(buyerB, membership, routerOutbound, LamportClock(), replyTimeoutMs = 10_000L)

        // Wire handlers
        handlers[r1] = { env, from ->
            when (env.type) {
                MutexFrameType.LOCK_REQUEST -> respR1.handleLockRequest(env, from)
                MutexFrameType.BUY_COMMIT   -> respR1.handleBuyCommit(env, from)
                else -> {}
            }
        }
        handlers[r2] = { env, from ->
            when (env.type) {
                MutexFrameType.LOCK_REQUEST -> respR2.handleLockRequest(env, from)
                MutexFrameType.BUY_COMMIT   -> respR2.handleBuyCommit(env, from)
                else -> {}
            }
        }
        handlers[r3] = { env, from ->
            when (env.type) {
                MutexFrameType.LOCK_REQUEST -> respR3.handleLockRequest(env, from)
                MutexFrameType.BUY_COMMIT   -> respR3.handleBuyCommit(env, from)
                else -> {}
            }
        }
        handlers[buyerA] = { env, _ ->
            if (env.type == MutexFrameType.LOCK_REPLY) origA.handleLockReply(env)
        }
        handlers[buyerB] = { env, _ ->
            if (env.type == MutexFrameType.LOCK_REPLY) origB.handleLockReply(env)
        }

        // Race both buyers.
        val outcomes = listOf(
            async { origA.buy(itemId, qty = 2) },
            async { origB.buy(itemId, qty = 2) },
        ).awaitAll()

        val successes = outcomes.filterIsInstance<BuyOutcome.Success>()
        val failures  = outcomes.filterIsInstance<BuyOutcome.Failed>()

        assertEquals(1, successes.size, "expected exactly 1 success, got $outcomes")
        assertEquals(1, failures.size,  "expected exactly 1 failure, got $outcomes")
        assertEquals(1, successes.first().remainingQty,  "remaining must be 3-2=1; got ${successes.first()}")

        // All three replicas converged to qty=1 (or stayed at 3 if neither write applied — that would be wrong).
        // Allow brief settle for the BUY_COMMIT writes.
        withTimeout(2_000L) {
            while (listOf(storeR1, storeR2, storeR3).any { it.get(itemId)!!.qty != 1 }) {
                delay(20)
            }
        }
        assertEquals(1, storeR1.get(itemId)!!.qty)
        assertEquals(1, storeR2.get(itemId)!!.qty)
        assertEquals(1, storeR3.get(itemId)!!.qty)

        // Tag order check across BOTH buyers — every [MUTEX-REQUEST] must be followed
        // by [MUTEX-ACQUIRED] then a [MARKET-BUY-*] then [MUTEX-RELEASED], from the same
        // buyer's perspective. We approximate by counting: each buyer emits exactly one of each.
        val list = captured.toList()
        assertEquals(2, list.count { it.startsWith("[MUTEX-REQUEST]") })
        assertEquals(2, list.count { it == "[MUTEX-ACQUIRED]" })
        assertEquals(2, list.count { it == "[MUTEX-RELEASED]" })
        assertEquals(1, list.count { it.startsWith("[MARKET-BUY-SUCCESS]") })
        assertEquals(1, list.count { it.startsWith("[MARKET-BUY-FAIL]") && it.contains("OUT_OF_STOCK") })
    }

    @Test fun `single buyer succeeds and the stock reflects the decrement on all replicas`() = runBlocking {
        val buyerA = NodeId("buyerA")
        val r1 = NodeId("r1"); val r2 = NodeId("r2"); val r3 = NodeId("r3")
        val replicas = listOf(r1, r2, r3)

        val s1 = ItemStore(); val s2 = ItemStore(); val s3 = ItemStore()
        val itemId = ItemId("00000000-0000-7000-8000-000000000888")
        val initial = StoredItem(itemId, "Phone", 5, NodeId("owner"), epoch = 1, lamport = 10)
        s1.upsert(initial); s2.upsert(initial); s3.upsert(initial)

        val handlers = mutableMapOf<NodeId, suspend (Envelope, NodeId) -> Unit>()
        val out = object : Replication.Outbound {
            override suspend fun send(toNodeId: NodeId, envelope: Envelope) {
                handlers[toNodeId]?.invoke(envelope, NodeId(envelope.from))
            }
        }
        val mem = ShardMembershipStore(
            ShardMembership(epoch = 1, lamport = 0,
                map = (0 until SHARD_COUNT).associate { ShardIndex(it) to replicas })
        )
        val rp1 = LockResponder(r1, s1, out); val rp2 = LockResponder(r2, s2, out); val rp3 = LockResponder(r3, s3, out)
        val orig = BuyOriginator(buyerA, mem, out, LamportClock())

        handlers[r1] = { env, from -> if (env.type == MutexFrameType.LOCK_REQUEST) rp1.handleLockRequest(env, from) else if (env.type == MutexFrameType.BUY_COMMIT) rp1.handleBuyCommit(env, from) }
        handlers[r2] = { env, from -> if (env.type == MutexFrameType.LOCK_REQUEST) rp2.handleLockRequest(env, from) else if (env.type == MutexFrameType.BUY_COMMIT) rp2.handleBuyCommit(env, from) }
        handlers[r3] = { env, from -> if (env.type == MutexFrameType.LOCK_REQUEST) rp3.handleLockRequest(env, from) else if (env.type == MutexFrameType.BUY_COMMIT) rp3.handleBuyCommit(env, from) }
        handlers[buyerA] = { env, _ -> if (env.type == MutexFrameType.LOCK_REPLY) orig.handleLockReply(env) }

        val result = orig.buy(itemId, qty = 2)
        assertTrue(result is BuyOutcome.Success && result.remainingQty == 3)

        withTimeout(2_000L) {
            while (listOf(s1, s2, s3).any { it.get(itemId)!!.qty != 3 }) delay(20)
        }
    }
}
