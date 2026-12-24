package io.github.luka380.peermarket.node.shard

import kotlinx.serialization.json.Json
import io.github.luka380.peermarket.shared.id.NodeId
import io.github.luka380.peermarket.shared.id.UuidV7
import io.github.luka380.peermarket.shared.proto.Envelope
import io.github.luka380.peermarket.shared.proto.ReplicateItemBody
import io.github.luka380.peermarket.shared.proto.ShardFrameType

class ReadRepair(
    private val selfId: NodeId,
    private val outbound: Replication.Outbound,
) {

    suspend fun repairIfNeeded(local: StoredItem, observed: StoredItem, observedFrom: NodeId) {
        if (!local.versionGreaterThan(observed)) return
        outbound.send(
            observedFrom,
            Envelope(
                type = ShardFrameType.REPLICATE_ITEM,
                msgId = UuidV7.newString(),
                from = selfId.value, to = observedFrom.value,
                lamport = local.lamport, epoch = local.epoch, ttl = 1,
                body = Json.encodeToJsonElement(
                    ReplicateItemBody.serializer(),
                    ReplicateItemBody(
                        itemId = local.id.value,
                        name = local.name, qty = local.qty, ownerId = local.ownerId.value,
                        epoch = local.epoch, lamport = local.lamport,
                    ),
                ),
            ),
        )
    }
}
