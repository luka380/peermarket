package io.github.luka380.peermarket.node.mutex

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import io.github.luka380.peermarket.node.log.MarketLogger
import io.github.luka380.peermarket.node.shard.Replication
import io.github.luka380.peermarket.node.shard.ShardMembershipStore
import io.github.luka380.peermarket.shared.id.ItemId
import io.github.luka380.peermarket.shared.id.NodeId
import io.github.luka380.peermarket.shared.id.UuidV7
import io.github.luka380.peermarket.shared.proto.BuyCommitBody
import io.github.luka380.peermarket.shared.proto.Envelope
import io.github.luka380.peermarket.shared.proto.LockReplyBody
import io.github.luka380.peermarket.shared.proto.LockRequestBody
import io.github.luka380.peermarket.shared.proto.MutexFrameType
import io.github.luka380.peermarket.shared.shard.shardOf
import io.github.luka380.peermarket.shared.time.LamportClock
import java.util.concurrent.ConcurrentHashMap

class BuyOriginator(
    private val selfId: NodeId,
    private val membership: ShardMembershipStore,
    private val outbound: Replication.Outbound,
    private val clock: LamportClock,
    private val replyTimeoutMs: Long = 8_000L,
) {
    private val inflight = ConcurrentHashMap<Long, InflightBuy>()

    private class InflightBuy(
        val itemId: ItemId,
        val requestedQty: Int,
        val replicas: List<NodeId>,
        val collected: MutableList<LockReplyBody> = mutableListOf(),
        val done: CompletableDeferred<List<LockReplyBody>> = CompletableDeferred(),
    )

    suspend fun buy(itemId: ItemId, qty: Int): BuyOutcome {
        MarketLogger.mutexRequest(itemId)

        val shard = shardOf(itemId)
        val replicas = membership.snapshot().replicasOf(shard)
        if (replicas.isEmpty()) return BuyOutcome.Failed("no_replicas")

        val requestTs = clock.tick()
        val infl = InflightBuy(itemId, qty, replicas)
        inflight[requestTs] = infl

        for (r in replicas) {
            outbound.send(
                r,
                Envelope(
                    type = MutexFrameType.LOCK_REQUEST,
                    msgId = UuidV7.newString(),
                    from = selfId.value, to = r.value,
                    lamport = requestTs, epoch = membership.snapshot().epoch, ttl = 1,
                    body = Json.encodeToJsonElement(
                        LockRequestBody.serializer(),
                        LockRequestBody(itemId.value, selfId.value, requestTs, qty),
                    ),
                ),
            )
        }

        val replies = try {
            withTimeout(replyTimeoutMs) { infl.done.await() }
        } catch (_: Throwable) {
            inflight.remove(requestTs)
            return BuyOutcome.Failed("lock_timeout")
        }

        // Advance our Lamport past the freshest observed itemLamport so our commit wins LWW.
        val maxItemLamport = replies.maxOfOrNull { it.itemLamport } ?: 0L
        clock.observe(maxItemLamport)

        MarketLogger.mutexAcquired()

        // Pick the freshest snapshot for the read-modify-write step.
        val freshest = replies.maxWithOrNull(
            compareBy<LockReplyBody>({ it.itemEpoch }, { it.itemLamport })
        ) ?: run {
            MarketLogger.buyFailOutOfStock(itemId)
            broadcastCommit(replicas, itemId, requestTs, accepted = false, newQty = 0, newEpoch = 0, newLamport = clock.tick())
            MarketLogger.mutexReleased()
            return BuyOutcome.Failed("no_state")
        }

        if (freshest.currentQty < qty) {
            MarketLogger.buyFailOutOfStock(itemId)
            broadcastCommit(
                replicas, itemId, requestTs, accepted = false,
                newQty = freshest.currentQty, newEpoch = freshest.itemEpoch, newLamport = clock.tick(),
            )
            MarketLogger.mutexReleased()
            return BuyOutcome.Failed("out_of_stock")
        }

        val newQty = freshest.currentQty - qty
        val newLamport = clock.tick()
        val newEpoch = freshest.itemEpoch
        MarketLogger.buySuccess(itemId, bought = qty, remaining = newQty)
        broadcastCommit(replicas, itemId, requestTs, accepted = true, newQty = newQty, newEpoch = newEpoch, newLamport = newLamport)
        MarketLogger.mutexReleased()
        return BuyOutcome.Success(itemId, qty, newQty)
    }

    /** Called by the dispatch loop when a LOCK_REPLY arrives. */
    fun handleLockReply(envelope: Envelope) {
        val body = Json.decodeFromJsonElement(LockReplyBody.serializer(), envelope.body)
        val infl = inflight[body.requestTs] ?: return
        synchronized(infl) {
            infl.collected.add(body)
            if (infl.collected.size >= infl.replicas.size && !infl.done.isCompleted) {
                infl.done.complete(infl.collected.toList())
                inflight.remove(body.requestTs)
            }
        }
    }

    private suspend fun broadcastCommit(
        replicas: List<NodeId>, itemId: ItemId, requestTs: Long,
        accepted: Boolean, newQty: Int, newEpoch: Long, newLamport: Long,
    ) {
        for (r in replicas) {
            outbound.send(
                r,
                Envelope(
                    type = MutexFrameType.BUY_COMMIT,
                    msgId = UuidV7.newString(),
                    from = selfId.value, to = r.value,
                    lamport = newLamport, epoch = newEpoch, ttl = 1,
                    body = Json.encodeToJsonElement(
                        BuyCommitBody.serializer(),
                        BuyCommitBody(itemId.value, selfId.value, requestTs, accepted, newQty, newEpoch, newLamport),
                    ),
                ),
            )
        }
    }
}

sealed interface BuyOutcome {
    data class Success(val itemId: ItemId, val qtyBought: Int, val remainingQty: Int) : BuyOutcome
    data class Failed(val reason: String) : BuyOutcome
}
