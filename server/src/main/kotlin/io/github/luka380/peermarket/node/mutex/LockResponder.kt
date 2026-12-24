package io.github.luka380.peermarket.node.mutex

import kotlinx.serialization.json.Json
import io.github.luka380.peermarket.node.shard.ItemStore
import io.github.luka380.peermarket.node.shard.Replication
import io.github.luka380.peermarket.node.shard.StoredItem
import io.github.luka380.peermarket.shared.id.ItemId
import io.github.luka380.peermarket.shared.id.NodeId
import io.github.luka380.peermarket.shared.proto.BuyCommitBody
import io.github.luka380.peermarket.shared.proto.Envelope
import io.github.luka380.peermarket.shared.proto.LockReplyBody
import io.github.luka380.peermarket.shared.proto.LockRequestBody
import io.github.luka380.peermarket.shared.proto.MutexFrameType
import java.util.concurrent.ConcurrentHashMap

class LockResponder(
    private val selfId: NodeId,
    private val store: ItemStore,
    private val outbound: Replication.Outbound,
) {
    private val locks = ConcurrentHashMap<ItemId, PerItemLockState>()

    suspend fun handleLockRequest(envelope: Envelope, from: NodeId) {
        val body = Json.decodeFromJsonElement(LockRequestBody.serializer(), envelope.body)
        val itemId = ItemId(body.itemId)
        val state = locks.computeIfAbsent(itemId) { PerItemLockState() }
        val granted = state.tryGrantOrEnqueue(
            PerItemLockState.Pending(NodeId(body.buyerId), body.requestTs, body.requestedQty),
        )
        if (granted) {
            sendLockReply(envelope, from, itemId, body)
        }
        // Else: hold the LOCK_REPLY until BUY_COMMIT from the current holder.
    }

    suspend fun handleBuyCommit(envelope: Envelope, from: NodeId) {
        val body = Json.decodeFromJsonElement(BuyCommitBody.serializer(), envelope.body)
        val itemId = ItemId(body.itemId)
        if (body.accepted) {
            val cur = store.get(itemId)
            if (cur != null) {
                store.forceUpsert(
                    StoredItem(
                        id = itemId,
                        name = cur.name,
                        qty = body.newQty,
                        ownerId = cur.ownerId,
                        epoch = body.newEpoch,
                        lamport = body.newLamport,
                    )
                )
            }
        }
        val state = locks[itemId] ?: return
        val next = state.releaseAndNext(NodeId(body.buyerId)) ?: return
        // Send the deferred LOCK_REPLY to the next buyer with current state.
        val item = store.get(itemId)
        val reply = if (item == null) {
            LockReplyBody(
                itemId = itemId.value, buyerId = next.buyerId.value, requestTs = next.requestTs,
                currentQty = 0, itemEpoch = 0, itemLamport = 0,
                itemName = "", itemOwnerId = "",
            )
        } else {
            LockReplyBody(
                itemId = itemId.value, buyerId = next.buyerId.value, requestTs = next.requestTs,
                currentQty = item.qty, itemEpoch = item.epoch, itemLamport = item.lamport,
                itemName = item.name, itemOwnerId = item.ownerId.value,
            )
        }
        outbound.send(
            next.buyerId,
            Envelope(
                type = MutexFrameType.LOCK_REPLY,
                msgId = "deferred-${itemId.value}-${next.requestTs}",
                from = selfId.value, to = next.buyerId.value,
                lamport = envelope.lamport, epoch = envelope.epoch, ttl = 1,
                body = Json.encodeToJsonElement(LockReplyBody.serializer(), reply),
            ),
        )
    }

    private suspend fun sendLockReply(envelope: Envelope, from: NodeId, itemId: ItemId, req: LockRequestBody) {
        val item = store.get(itemId)
        val body = if (item == null) {
            LockReplyBody(itemId.value, req.buyerId, req.requestTs, 0, 0, 0, "", "")
        } else {
            LockReplyBody(
                itemId.value, req.buyerId, req.requestTs,
                item.qty, item.epoch, item.lamport, item.name, item.ownerId.value,
            )
        }
        outbound.send(
            from,
            Envelope(
                type = MutexFrameType.LOCK_REPLY,
                msgId = envelope.msgId,
                from = selfId.value, to = from.value,
                lamport = envelope.lamport, epoch = envelope.epoch, ttl = 1,
                body = Json.encodeToJsonElement(LockReplyBody.serializer(), body),
            ),
        )
    }
}
