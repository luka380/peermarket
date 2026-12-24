package io.github.luka380.peermarket.node.shard

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import java.util.concurrent.ConcurrentHashMap
import io.github.luka380.peermarket.shared.id.ItemId
import io.github.luka380.peermarket.shared.id.NodeId
import io.github.luka380.peermarket.shared.id.UuidV7
import io.github.luka380.peermarket.shared.proto.Envelope
import io.github.luka380.peermarket.shared.proto.ListItemAckBody
import io.github.luka380.peermarket.shared.proto.ListItemBody
import io.github.luka380.peermarket.shared.proto.ReplicateAckBody
import io.github.luka380.peermarket.shared.proto.ReplicateItemBody
import io.github.luka380.peermarket.shared.proto.ShardFrameType
import io.github.luka380.peermarket.shared.shard.shardOf

/**
 * Implements the primary-write-quorum replication for items.
 *
 * Originator -> primary: LIST_ITEM
 * primary -> followers: REPLICATE_ITEM (and self-upsert)
 * followers -> primary: REPLICATE_ACK
 * primary -> originator: LIST_ITEM_ACK
 */
class Replication(
    private val selfId: NodeId,
    private val membership: ShardMembershipStore,
    private val store: ItemStore,
    private val outbound: Outbound,
    private val writeQuorum: Int,
    private val scope: CoroutineScope =
        CoroutineScope(Dispatchers.Default + SupervisorJob()),
    private val ackTimeoutMs: Long = 5_000L,
) {
    interface Outbound {
        suspend fun send(toNodeId: NodeId, envelope: Envelope)
    }

    /** itemId -> pending ack counter + result deferred. */
    private val inflight = ConcurrentHashMap<ItemId, InflightWrite>()

    private data class InflightWrite(
        var acksRemaining: Int,
        val result: CompletableDeferred<ListItemAckBody>,
    )

    /** Primary entry-point for LIST_ITEM. Returns the body of the LIST_ITEM_ACK.
     *  [origMsgId] is the msgId of the incoming LIST_ITEM envelope; it is echoed back
     *  in the LIST_ITEM_ACK so the originator can correlate the response. */
    suspend fun handleListItem(body: ListItemBody, replyTo: NodeId, origMsgId: String): ListItemAckBody {
        val shard = shardOf(ItemId(body.itemId))
        val replicas = membership.snapshot().replicasOf(shard)
        if (selfId != replicas.firstOrNull()) {
            return ListItemAckBody(body.itemId, accepted = false, reason = "not_primary")
        }

        // Persist locally first (self counts toward quorum).
        store.upsert(
            StoredItem(
                id = ItemId(body.itemId),
                name = body.name,
                qty = body.qty,
                ownerId = NodeId(body.ownerId),
                epoch = body.epoch,
                lamport = body.lamport,
            )
        )

        val followers = replicas.drop(1)
        val target = (writeQuorum - 1).coerceAtLeast(0)
        if (target == 0 || followers.isEmpty()) {
            val ack = ListItemAckBody(body.itemId, accepted = true)
            outbound.send(replyTo, ackEnvelope(replyTo, ack, body.lamport, origMsgId))
            return ack
        }

        val deferred = CompletableDeferred<ListItemAckBody>()
        inflight[ItemId(body.itemId)] = InflightWrite(acksRemaining = target, result = deferred)

        for (f in followers) {
            scope.launch {
                outbound.send(
                    f,
                    replicateEnvelope(
                        toNodeId = f,
                        item = body,
                    ),
                )
            }
        }

        val ack = try {
            withTimeout(ackTimeoutMs) { deferred.await() }
        } catch (_: Throwable) {
            inflight.remove(ItemId(body.itemId))
            ListItemAckBody(body.itemId, accepted = false, reason = "quorum_failed")
        }
        outbound.send(replyTo, ackEnvelope(replyTo, ack, body.lamport, origMsgId))
        return ack
    }

    /**
     * Anti-entropy: push every locally-held item to the CURRENT replica set of its
     * shard (minus self). Idempotent via the receiver's LWW [ItemStore.upsert], so
     * re-pushes never clobber a fresher (e.g. post-buy) version.
     *
     * This closes the re-replication gap: when membership grows or a shard is
     * reassigned, nodes that became replicas after an item was listed never received
     * it (replication only ran at list time). The OWNER and any current replica
     * re-push, so within one cycle every current replica holds the item and `buy`
     * resolves stock correctly. A node holding a stale copy that is neither the owner
     * nor a current replica stays silent (it isn't responsible for propagation).
     */
    suspend fun antiEntropyPush() {
        val snap = membership.snapshot()
        for (item in store.snapshot()) {
            val replicas = snap.replicasOf(shardOf(item.id))
            val responsible = item.ownerId == selfId || selfId in replicas
            if (!responsible) continue
            for (r in replicas) {
                if (r == selfId) continue
                outbound.send(r, replicateEnvelopeFor(r, item))
            }
        }
    }

    private fun replicateEnvelopeFor(toNodeId: NodeId, item: StoredItem): Envelope =
        Envelope(
            type = ShardFrameType.REPLICATE_ITEM,
            msgId = UuidV7.newString(),
            from = selfId.value, to = toNodeId.value,
            lamport = item.lamport, epoch = item.epoch, ttl = 1,
            body = Json.encodeToJsonElement(
                ReplicateItemBody.serializer(),
                ReplicateItemBody(
                    itemId = item.id.value,
                    name = item.name, qty = item.qty, ownerId = item.ownerId.value,
                    epoch = item.epoch, lamport = item.lamport,
                ),
            ),
        )

    fun handleReplicateAck(body: ReplicateAckBody) {
        val key = ItemId(body.itemId)
        val pending = inflight[key] ?: return
        synchronized(pending) {
            pending.acksRemaining--
            if (pending.acksRemaining <= 0 && !pending.result.isCompleted) {
                pending.result.complete(ListItemAckBody(body.itemId, accepted = true))
                inflight.remove(key)
            }
        }
    }

    /** Follower entry-point. Upserts and replies with REPLICATE_ACK. */
    suspend fun handleReplicateItem(body: ReplicateItemBody, from: NodeId) {
        store.upsert(
            StoredItem(
                id = ItemId(body.itemId),
                name = body.name,
                qty = body.qty,
                ownerId = NodeId(body.ownerId),
                epoch = body.epoch,
                lamport = body.lamport,
            )
        )
        outbound.send(
            from,
            Envelope(
                type = ShardFrameType.REPLICATE_ACK,
                msgId = UuidV7.newString(),
                from = selfId.value, to = from.value,
                lamport = body.lamport, epoch = body.epoch, ttl = 1,
                body = Json.encodeToJsonElement(
                    ReplicateAckBody.serializer(),
                    ReplicateAckBody(itemId = body.itemId, epoch = body.epoch, lamport = body.lamport),
                ),
            ),
        )
    }

    private fun replicateEnvelope(toNodeId: NodeId, item: ListItemBody): Envelope =
        Envelope(
            type = ShardFrameType.REPLICATE_ITEM,
            msgId = UuidV7.newString(),
            from = selfId.value, to = toNodeId.value,
            lamport = item.lamport, epoch = item.epoch, ttl = 1,
            body = Json.encodeToJsonElement(
                ReplicateItemBody.serializer(),
                ReplicateItemBody(
                    itemId = item.itemId,
                    name = item.name, qty = item.qty, ownerId = item.ownerId,
                    epoch = item.epoch, lamport = item.lamport,
                ),
            ),
        )

    private fun ackEnvelope(toNodeId: NodeId, ack: ListItemAckBody, lamport: Long, msgId: String): Envelope =
        Envelope(
            type = ShardFrameType.LIST_ITEM_ACK,
            msgId = msgId,
            from = selfId.value, to = toNodeId.value,
            lamport = lamport, epoch = 0, ttl = 1,
            body = Json.encodeToJsonElement(ListItemAckBody.serializer(), ack),
        )
}
