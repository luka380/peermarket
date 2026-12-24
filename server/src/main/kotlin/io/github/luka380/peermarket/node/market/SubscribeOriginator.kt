package io.github.luka380.peermarket.node.market

import kotlinx.serialization.json.Json
import io.github.luka380.peermarket.node.shard.Replication
import io.github.luka380.peermarket.shared.id.NodeId
import io.github.luka380.peermarket.shared.id.UuidV7
import io.github.luka380.peermarket.shared.proto.Envelope
import io.github.luka380.peermarket.shared.proto.MarketFrameType
import io.github.luka380.peermarket.shared.proto.SubRegisterBody
import io.github.luka380.peermarket.shared.time.LamportClock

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
