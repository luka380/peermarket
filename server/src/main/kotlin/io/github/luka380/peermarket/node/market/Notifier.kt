package io.github.luka380.peermarket.node.market

import kotlinx.serialization.json.Json
import io.github.luka380.peermarket.node.shard.Replication
import io.github.luka380.peermarket.shared.id.ItemId
import io.github.luka380.peermarket.shared.id.NodeId
import io.github.luka380.peermarket.shared.id.UuidV7
import io.github.luka380.peermarket.shared.proto.Envelope
import io.github.luka380.peermarket.shared.proto.MarketFrameType
import io.github.luka380.peermarket.shared.proto.SubNotifyBody
import io.github.luka380.peermarket.shared.time.LamportClock

class Notifier(
    private val selfId: NodeId,
    private val outbound: Replication.Outbound,
    private val subs: SubscriptionStore,
    private val clock: LamportClock,
) {
    suspend fun notifyListed(itemId: ItemId) {
        val ts = clock.tick()
        subs.snapshot().forEach { peerAddr ->
            outbound.send(
                NodeId(peerAddr.nodeId),
                Envelope(
                    type = MarketFrameType.SUB_NOTIFY,
                    msgId = UuidV7.newString(),
                    from = selfId.value, to = peerAddr.nodeId,
                    lamport = ts, epoch = 0, ttl = 1,
                    body = Json.encodeToJsonElement(
                        SubNotifyBody.serializer(),
                        SubNotifyBody(publisherId = selfId.value, itemId = itemId.value),
                    ),
                ),
            )
        }
    }
}
