package io.github.luka380.peermarket.node.failure

import kotlinx.serialization.json.Json
import io.github.luka380.peermarket.node.shard.Replication
import io.github.luka380.peermarket.shared.id.NodeId
import io.github.luka380.peermarket.shared.proto.Envelope
import io.github.luka380.peermarket.shared.proto.FailureFrameType
import io.github.luka380.peermarket.shared.proto.WitnessReplyBody
import io.github.luka380.peermarket.shared.proto.WitnessRequestBody

class WitnessResponder(
    private val selfId: NodeId,
    private val tracker: FailureTracker,
    private val outbound: Replication.Outbound,
    private val weakFailMs: () -> Long,
) {
    suspend fun handle(envelope: Envelope, from: NodeId) {
        val body = Json.decodeFromJsonElement(WitnessRequestBody.serializer(), envelope.body)
        val suspect = NodeId(body.suspectNodeId)
        val stale = tracker.staleMs(suspect)
        val ok = stale != null && stale >= weakFailMs()
        outbound.send(
            from,
            Envelope(
                type = FailureFrameType.WITNESS_REPLY,
                msgId = envelope.msgId,
                from = selfId.value, to = from.value,
                lamport = envelope.lamport, epoch = envelope.epoch, ttl = 1,
                body = Json.encodeToJsonElement(
                    WitnessReplyBody.serializer(),
                    WitnessReplyBody(body.suspectNodeId, ok = ok, staleMs = stale ?: -1L),
                ),
            ),
        )
    }
}
