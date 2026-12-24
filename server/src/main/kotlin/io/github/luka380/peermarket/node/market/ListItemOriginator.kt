package io.github.luka380.peermarket.node.market

import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import io.github.luka380.peermarket.node.log.MarketLogger
import io.github.luka380.peermarket.node.shard.Replication
import io.github.luka380.peermarket.node.shard.ShardMembershipStore
import io.github.luka380.peermarket.shared.id.ItemId
import io.github.luka380.peermarket.shared.id.NodeId
import io.github.luka380.peermarket.shared.id.UuidV7
import io.github.luka380.peermarket.shared.proto.Envelope
import io.github.luka380.peermarket.shared.proto.ListItemAckBody
import io.github.luka380.peermarket.shared.proto.ListItemBody
import io.github.luka380.peermarket.shared.proto.ShardFrameType
import io.github.luka380.peermarket.shared.shard.shardOf
import io.github.luka380.peermarket.shared.time.LamportClock

class ListItemOriginator(
    private val selfId: NodeId,
    private val membership: ShardMembershipStore,
    private val outbound: Replication.Outbound,
    private val clock: LamportClock,
    private val pending: OriginatorPending<ListItemAckBody>,
    private val ackTimeoutMs: Long = 5_000L,
) {

    /** Returns the ack body. Emits [MARKET-LIST] if accepted.
     *  [explicitId], when non-null/non-blank, is used verbatim as the item id so a
     *  caller (or a pre-written input file) can choose ids; otherwise one is minted. */
    suspend fun publish(name: String, qty: Int, explicitId: String? = null): ListItemAckBody {
        val itemId = explicitId?.takeIf { it.isNotBlank() } ?: UuidV7.newString()
        val ts = clock.tick()
        val shard = shardOf(ItemId(itemId))
        val primary = membership.snapshot().primaryOf(shard)
            ?: return ListItemAckBody(itemId, accepted = false, reason = "no_primary")

        val msgId = UuidV7.newString()
        val deferred = pending.register(msgId)
        val body = ListItemBody(
            itemId = itemId, name = name, qty = qty, ownerId = selfId.value,
            epoch = membership.snapshot().epoch, lamport = ts,
        )
        outbound.send(
            primary,
            Envelope(
                type = ShardFrameType.LIST_ITEM,
                msgId = msgId,
                from = selfId.value, to = primary.value,
                lamport = ts, epoch = membership.snapshot().epoch, ttl = 1,
                body = Json.encodeToJsonElement(ListItemBody.serializer(), body),
            ),
        )
        val ack = try { withTimeout(ackTimeoutMs) { deferred.await() } }
        catch (_: Throwable) {
            pending.cancel(msgId)
            return ListItemAckBody(itemId, accepted = false, reason = "ack_timeout")
        }
        if (ack.accepted) MarketLogger.marketList(ItemId(itemId), name, qty)
        return ack
    }
}
