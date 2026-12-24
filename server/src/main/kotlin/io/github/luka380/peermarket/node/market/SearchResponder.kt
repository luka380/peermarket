package io.github.luka380.peermarket.node.market

import kotlinx.serialization.json.Json
import io.github.luka380.peermarket.node.shard.ItemStore
import io.github.luka380.peermarket.node.shard.Replication
import io.github.luka380.peermarket.node.transport.SeenMessages
import io.github.luka380.peermarket.shared.id.NodeId
import io.github.luka380.peermarket.shared.proto.Envelope
import io.github.luka380.peermarket.shared.proto.MarketFrameType
import io.github.luka380.peermarket.shared.proto.SearchQueryBody
import io.github.luka380.peermarket.shared.proto.SearchResultBody
import io.github.luka380.peermarket.shared.proto.SearchResultItem

/**
 * Handles incoming SEARCH_QUERY envelopes.
 *
 *   1. Idempotency by msgId — a node responds + forwards at most ONCE per
 *      query, regardless of how many forwarders deliver the same envelope.
 *   2. Local matches are sent DIRECTLY to the originator (its host:port is
 *      carried in the body) so multi-hop forwarders don't need reverse-path
 *      state.
 *   3. The envelope is then re-broadcast to this node's neighbors (except the
 *      previous hop and the originator) with ttl-1, so reach extends past
 *      level-1 neighbours.
 */
class SearchResponder(
    private val selfId: NodeId,
    private val store: ItemStore,
    private val outbound: Replication.Outbound,
    private val neighborsOf: () -> List<NodeId> = { emptyList() },
) {
    private val seenQueries = SeenMessages(capacity = 4096)

    suspend fun handle(envelope: Envelope, from: NodeId) {
        // Per-query dedupe by msgId only — the transport-level (msgId, from)
        // cache wouldn't catch a forwarder-arrived duplicate (same msgId,
        // different `from`). This one does.
        if (seenQueries.seenOrRecord("query@${envelope.msgId}")) return

        val body = Json.decodeFromJsonElement(SearchQueryBody.serializer(), envelope.body)

        // 1. Local matches → reply directly to originator.
        val matches = store.snapshot()
            .filter { it.name.contains(body.query, ignoreCase = true) }
            .map {
                SearchResultItem(
                    itemId = it.id.value, name = it.name, qty = it.qty,
                    ownerId = it.ownerId.value, epoch = it.epoch, lamport = it.lamport,
                )
            }
        val replyTarget: NodeId = when {
            body.originatorNodeId.isEmpty() -> from  // legacy: respond to immediate sender
            body.originatorHost.isNotEmpty() && body.originatorPort > 0 ->
                NodeId("${body.originatorHost}:${body.originatorPort}")  // outboundAdapter resolves
            else -> NodeId(body.originatorNodeId)
        }
        outbound.send(
            replyTarget,
            Envelope(
                type = MarketFrameType.SEARCH_RESULT,
                msgId = envelope.msgId,                          // echo originator's msgId
                from = selfId.value, to = replyTarget.value,
                lamport = envelope.lamport, epoch = envelope.epoch, ttl = 1,
                body = Json.encodeToJsonElement(
                    SearchResultBody.serializer(),
                    SearchResultBody(matches),
                ),
            ),
        )

        // 2. Forward to OWN neighbors (except the prev hop and the originator)
        //    with decremented ttl. Loop protection comes from SeenMessages
        //    above + the transport-level dedupe.
        if (envelope.ttl > 1) {
            val forwarded = envelope.copy(
                from = selfId.value,
                ttl = envelope.ttl - 1,
            )
            for (n in neighborsOf()) {
                if (n == from) continue
                if (n.value == body.originatorNodeId) continue
                if (n == selfId) continue
                outbound.send(
                    n,
                    forwarded.copy(to = n.value),
                )
            }
        }
    }
}
