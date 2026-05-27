package org.example.peermarket.node.market

import kotlinx.serialization.json.Json
import org.example.peermarket.node.shard.Replication
import org.example.peermarket.shared.id.NodeId
import org.example.peermarket.shared.id.UuidV7
import org.example.peermarket.shared.proto.Envelope
import org.example.peermarket.shared.proto.MarketFrameType
import org.example.peermarket.shared.proto.SubRegisterBody
import org.example.peermarket.shared.time.LamportClock

class SubscribeOriginator(
    private val selfId: NodeId,
    private val outbound: Replication.Outbound,
    private val clock: LamportClock,
    private val selfHost: String,
    private val selfPort: Int,
) {

    /** Sends SUB_REGISTER to [targetNodeId]; caller knows the host:port already. */
    suspend fun subscribe(targetNodeId: NodeId) {
        val ts = clock.tick()
        outbound.send(
            targetNodeId,
            Envelope(
                type = MarketFrameType.SUB_REGISTER,
                msgId = UuidV7.newString(),
                from = selfId.value, to = targetNodeId.value,
                lamport = ts, epoch = 0, ttl = 1,
                body = Json.encodeToJsonElement(
                    SubRegisterBody.serializer(),
                    SubRegisterBody(
                        subscriberNodeId = selfId.value,
                        subscriberHost = selfHost,
                        subscriberPort = selfPort,
                    ),
                ),
            ),
        )
    }
}
