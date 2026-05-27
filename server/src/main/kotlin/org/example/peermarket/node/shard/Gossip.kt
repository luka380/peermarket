package org.example.peermarket.node.shard

import kotlinx.serialization.json.Json
import org.example.peermarket.shared.id.NodeId
import org.example.peermarket.shared.id.UuidV7
import org.example.peermarket.shared.proto.Envelope
import org.example.peermarket.shared.proto.MembershipEntry
import org.example.peermarket.shared.proto.MembershipGossipBody
import org.example.peermarket.shared.proto.ShardFrameType
import org.example.peermarket.shared.shard.ShardIndex

object Gossip {

    fun encodeFull(store: ShardMembershipStore, selfId: NodeId): MembershipGossipBody {
        val s = store.snapshot()
        return MembershipGossipBody(
            epoch = s.epoch,
            lamport = s.lamport,
            entries = s.map.entries.map { (k, v) -> MembershipEntry(k.value, v.map { it.value }) },
        )
    }

    fun decodeAndMerge(store: ShardMembershipStore, body: MembershipGossipBody): ShardMembership {
        val incoming = ShardMembership(
            epoch = body.epoch,
            lamport = body.lamport,
            map = body.entries.associate { ShardIndex(it.shardIndex) to it.members.map { id -> NodeId(id) } },
        )
        return store.merge(incoming)
    }

    fun envelopeFor(
        selfId: NodeId,
        toNodeId: NodeId,
        body: MembershipGossipBody,
        lamport: Long,
        epoch: Long,
    ): Envelope = Envelope(
        type = ShardFrameType.MEMBERSHIP_GOSSIP,
        msgId = UuidV7.newString(),
        from = selfId.value,
        to = toNodeId.value,
        lamport = lamport, epoch = epoch, ttl = 1,
        body = Json.encodeToJsonElement(MembershipGossipBody.serializer(), body),
    )
}
