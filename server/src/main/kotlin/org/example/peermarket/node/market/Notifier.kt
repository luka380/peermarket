package org.example.peermarket.node.market

import kotlinx.serialization.json.Json
import org.example.peermarket.node.shard.Replication
import org.example.peermarket.shared.id.ItemId
import org.example.peermarket.shared.id.NodeId
import org.example.peermarket.shared.id.UuidV7
import org.example.peermarket.shared.proto.Envelope
import org.example.peermarket.shared.proto.MarketFrameType
import org.example.peermarket.shared.proto.SubNotifyBody
import org.example.peermarket.shared.time.LamportClock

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
