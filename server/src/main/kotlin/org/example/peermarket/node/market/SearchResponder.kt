package org.example.peermarket.node.market

import kotlinx.serialization.json.Json
import org.example.peermarket.node.shard.ItemStore
import org.example.peermarket.node.shard.Replication
import org.example.peermarket.shared.id.NodeId
import org.example.peermarket.shared.proto.Envelope
import org.example.peermarket.shared.proto.MarketFrameType
import org.example.peermarket.shared.proto.SearchQueryBody
import org.example.peermarket.shared.proto.SearchResultBody
import org.example.peermarket.shared.proto.SearchResultItem

class SearchResponder(
    private val selfId: NodeId,
    private val store: ItemStore,
    private val outbound: Replication.Outbound,
) {

    suspend fun handle(envelope: Envelope, from: NodeId) {
        val body = Json.decodeFromJsonElement(SearchQueryBody.serializer(), envelope.body)
        val matches = store.snapshot()
            .filter { it.name.contains(body.query, ignoreCase = true) }
            .map {
                SearchResultItem(
                    itemId = it.id.value, name = it.name, qty = it.qty,
                    ownerId = it.ownerId.value, epoch = it.epoch, lamport = it.lamport,
                )
            }
        outbound.send(
            from,
            Envelope(
                type = MarketFrameType.SEARCH_RESULT,
                msgId = envelope.msgId,                    // echo originator's msgId
                from = selfId.value, to = from.value,
                lamport = envelope.lamport, epoch = envelope.epoch, ttl = 1,
                body = Json.encodeToJsonElement(
                    SearchResultBody.serializer(),
                    SearchResultBody(matches),
                ),
            ),
        )
    }
}
