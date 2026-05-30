package org.example.peermarket.node.shard

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.serialization.json.Json
import org.example.peermarket.shared.id.NodeId
import org.example.peermarket.shared.proto.Envelope
import org.example.peermarket.shared.proto.ListItemBody
import org.example.peermarket.shared.proto.MembershipGossipBody
import org.example.peermarket.shared.proto.ReplicateAckBody
import org.example.peermarket.shared.proto.ReplicateItemBody
import org.example.peermarket.shared.proto.ShardFrameType

class ShardManager(
    val selfId: NodeId,
    val membership: ShardMembershipStore,
    val store: ItemStore,
    val replication: Replication,
    val readRepair: ReadRepair,
    private val scope: CoroutineScope =
        CoroutineScope(Dispatchers.Default + SupervisorJob()),
    private val directory: org.example.peermarket.node.topology.Directory? = null,
) {

    /** Dispatch any shard-related inbound envelope. Returns true if handled. */
    fun handle(envelope: Envelope, replyTo: NodeId): Boolean {
        when (envelope.type) {
            ShardFrameType.MEMBERSHIP_GOSSIP -> {
                val body = Json.decodeFromJsonElement(MembershipGossipBody.serializer(), envelope.body)
                Gossip.decodeAndMerge(membership, body, directory)
                return true
            }
            ShardFrameType.LIST_ITEM -> {
                val body = Json.decodeFromJsonElement(ListItemBody.serializer(), envelope.body)
                scope.launch { replication.handleListItem(body, replyTo = replyTo, origMsgId = envelope.msgId) }
                return true
            }
            ShardFrameType.REPLICATE_ITEM -> {
                val body = Json.decodeFromJsonElement(ReplicateItemBody.serializer(), envelope.body)
                scope.launch { replication.handleReplicateItem(body, from = replyTo) }
                return true
            }
            ShardFrameType.REPLICATE_ACK -> {
                val body = Json.decodeFromJsonElement(ReplicateAckBody.serializer(), envelope.body)
                replication.handleReplicateAck(body)
                return true
            }
            ShardFrameType.LIST_ITEM_ACK -> {
                // Originator side handled at the call site.
                return true
            }
        }
        return false
    }
}
