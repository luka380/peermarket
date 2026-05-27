package org.example.peermarket.node.market

import kotlinx.serialization.json.Json
import org.example.peermarket.node.shard.Replication
import org.example.peermarket.node.shard.ShardMembershipStore
import org.example.peermarket.shared.id.NodeId
import org.example.peermarket.shared.proto.Envelope
import org.example.peermarket.shared.proto.MarketFrameType
import org.example.peermarket.shared.proto.SearchQueryBody

class SearchScatter(
    private val selfId: NodeId,
    private val membership: ShardMembershipStore,
    private val outbound: Replication.Outbound,
) {

    /**
     * Sends SEARCH_QUERY to ONE replica of every shard, deduplicating by
     * peer (no node gets two copies of the same query). The msgId is the
     * caller's correlation key — the gather side uses it.
     */
    suspend fun scatter(query: String, msgId: String, lamport: Long, epoch: Long) {
        val snapshot = membership.snapshot()
        val targets = HashSet<NodeId>()
        for ((_, replicas) in snapshot.map) {
            // Prefer a replica that isn't already targeted.
            val target = replicas.firstOrNull { it !in targets && it != selfId } ?: continue
            targets.add(target)
        }
        for (target in targets) {
            outbound.send(
                target,
                Envelope(
                    type = MarketFrameType.SEARCH_QUERY,
                    msgId = msgId,
                    from = selfId.value, to = target.value,
                    lamport = lamport, epoch = epoch, ttl = 2,
                    body = Json.encodeToJsonElement(
                        SearchQueryBody.serializer(),
                        SearchQueryBody(query),
                    ),
                ),
            )
        }
    }
}
