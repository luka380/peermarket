package io.github.luka380.peermarket.node.market

import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import io.github.luka380.peermarket.node.shard.ItemStore
import io.github.luka380.peermarket.node.shard.Replication
import io.github.luka380.peermarket.node.shard.StoredItem
import io.github.luka380.peermarket.shared.id.ItemId
import io.github.luka380.peermarket.shared.id.NodeId
import io.github.luka380.peermarket.shared.proto.Envelope
import io.github.luka380.peermarket.shared.proto.MarketFrameType
import io.github.luka380.peermarket.shared.proto.SearchQueryBody
import io.github.luka380.peermarket.shared.proto.SearchResultBody
import java.util.concurrent.ConcurrentLinkedQueue
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

private class FakeOutResponder : Replication.Outbound {
    val sent = ConcurrentLinkedQueue<Pair<NodeId, Envelope>>()
    override suspend fun send(toNodeId: NodeId, envelope: Envelope) { sent += toNodeId to envelope }
}

class SearchResponderTest {

    @Test fun `match emits a SEARCH_RESULT with the matching items`() = runBlocking {
        val store = ItemStore()
        store.upsert(StoredItem(ItemId("i1"), "Brz Telefon", 3, NodeId("a"), 1, 10))
        store.upsert(StoredItem(ItemId("i2"), "Knjiga", 1, NodeId("a"), 1, 11))
        val outbound = FakeOutResponder()
        val responder = SearchResponder(NodeId("self"), store, outbound)

        val q = Envelope(
            type = MarketFrameType.SEARCH_QUERY,
            msgId = "M1",
            from = "originator", to = "self",
            lamport = 5, epoch = 1, ttl = 2,
            body = Json.encodeToJsonElement(SearchQueryBody.serializer(), SearchQueryBody("telefon")),
        )
        responder.handle(q, from = NodeId("originator"))

        assertEquals(1, outbound.sent.size)
        val (to, env) = outbound.sent.first()
        assertEquals(NodeId("originator"), to)
        assertEquals(MarketFrameType.SEARCH_RESULT, env.type)
        assertEquals("M1", env.msgId)
        val body = Json.decodeFromJsonElement(SearchResultBody.serializer(), env.body)
        assertEquals(1, body.matches.size)
        assertEquals("i1", body.matches.first().itemId)
    }

    @Test fun `no match still replies with empty result`() = runBlocking {
        val outbound = FakeOutResponder()
        val responder = SearchResponder(NodeId("self"), ItemStore(), outbound)
        val q = Envelope(
            type = MarketFrameType.SEARCH_QUERY,
            msgId = "M2",
            from = "originator", to = "self",
            lamport = 5, epoch = 1, ttl = 2,
            body = Json.encodeToJsonElement(SearchQueryBody.serializer(), SearchQueryBody("nothing")),
        )
        responder.handle(q, from = NodeId("originator"))
        assertEquals(1, outbound.sent.size)
        val body = Json.decodeFromJsonElement(SearchResultBody.serializer(), outbound.sent.first().second.body)
        assertTrue(body.matches.isEmpty())
    }
}
