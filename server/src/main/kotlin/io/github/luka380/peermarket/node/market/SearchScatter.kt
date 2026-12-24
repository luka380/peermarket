package io.github.luka380.peermarket.node.market

import kotlinx.serialization.json.Json
import io.github.luka380.peermarket.node.shard.Replication
import io.github.luka380.peermarket.node.shard.ShardMembershipStore
import io.github.luka380.peermarket.shared.id.NodeId
import io.github.luka380.peermarket.shared.proto.Envelope
import io.github.luka380.peermarket.shared.proto.MarketFrameType
import io.github.luka380.peermarket.shared.proto.SearchQueryBody

/**
 * Broadcasts SEARCH_QUERY across the network.
 *
 * In production [neighborsOf] returns the live finger-table neighbors and we
 * flood to every neighbor with ttl=[ttl]; the receiver's [SearchResponder] then
 * forwards onward, deduped globally by msgId via that node's seen-queries
 * cache, until ttl=0. Reach therefore extends past level-1 neighbours.
 *
 * If [neighborsOf] is empty (the legacy in-process tests do this) we fall back
 * to the old shard-replica targeting against [membership].
 */
class SearchScatter(
    private val selfId: NodeId,
    private val membership: ShardMembershipStore,
    private val outbound: Replication.Outbound,
    private val selfHost: String = "",
    private val selfPort: Int = 0,
    private val neighborsOf: () -> List<NodeId> = { emptyList() },
    private val ttl: Int = 4,
) {

    suspend fun scatter(query: String, msgId: String, lamport: Long, epoch: Long) {
        val targets: List<NodeId> = run {
            val nbr = neighborsOf()
            if (nbr.isNotEmpty()) nbr
            else {
                // Legacy path: hit one replica per shard.
                val snapshot = membership.snapshot()
                val seen = HashSet<NodeId>()
                for ((_, replicas) in snapshot.map) {
                    replicas.firstOrNull { it !in seen && it != selfId }?.let { seen.add(it) }
                }
                seen.toList()
            }
        }
        val body = SearchQueryBody(
            query = query,
            originatorNodeId = selfId.value,
            originatorHost = selfHost,
            originatorPort = selfPort,
        )
        val encoded = Json.encodeToJsonElement(SearchQueryBody.serializer(), body)
        for (target in targets) {
            outbound.send(
                target,
                Envelope(
                    type = MarketFrameType.SEARCH_QUERY,
                    msgId = msgId,                 // global correlation id; dedupe key
                    from = selfId.value, to = target.value,
                    lamport = lamport, epoch = epoch, ttl = ttl,
                    body = encoded,
                ),
            )
        }
    }
}
