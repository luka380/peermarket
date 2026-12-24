package io.github.luka380.peermarket.node.market

import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import io.github.luka380.peermarket.node.log.MarketLogger
import io.github.luka380.peermarket.node.shard.ItemStore
import io.github.luka380.peermarket.node.shard.Replication
import io.github.luka380.peermarket.node.shard.ShardMembership
import io.github.luka380.peermarket.node.shard.ShardMembershipStore
import io.github.luka380.peermarket.shared.id.ItemId
import io.github.luka380.peermarket.shared.id.NodeId
import io.github.luka380.peermarket.shared.proto.Envelope
import io.github.luka380.peermarket.shared.proto.ListItemAckBody
import io.github.luka380.peermarket.shared.proto.ListItemBody
import io.github.luka380.peermarket.shared.proto.MarketFrameType
import io.github.luka380.peermarket.shared.proto.ShardFrameType
import io.github.luka380.peermarket.shared.proto.SearchResultBody
import io.github.luka380.peermarket.shared.proto.SearchResultItem
import io.github.luka380.peermarket.shared.shard.SHARD_COUNT
import io.github.luka380.peermarket.shared.shard.ShardIndex
import io.github.luka380.peermarket.shared.time.LamportClock
import java.util.concurrent.ConcurrentLinkedQueue
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertTrue

private class FakeOut2 : Replication.Outbound {
    val sent = ConcurrentLinkedQueue<Pair<NodeId, Envelope>>()
    override suspend fun send(toNodeId: NodeId, envelope: Envelope) { sent += toNodeId to envelope }
}

class CommandServiceTest {

    private val captured = mutableListOf<String>()
    @BeforeTest fun install() { synchronized(captured) { captured.clear() }; MarketLogger.sink = { synchronized(captured) { captured.add(it) } } }
    @AfterTest  fun restore() { MarketLogger.sink = ::println }

    private fun memSinglePrimary(p: NodeId): ShardMembershipStore {
        val map = (0 until SHARD_COUNT).associate { ShardIndex(it) to listOf(p) }
        return ShardMembershipStore(ShardMembership(epoch = 1, lamport = 0, map = map))
    }

    @Test fun `list_item emits MARKET-LIST and notifies subscribers`() = runBlocking {
        val selfId = NodeId("self")
        val outbound = FakeOut2()
        val membership = memSinglePrimary(selfId)
        val service = CommandService(
            selfId = selfId, selfHost = "127.0.0.1", selfPort = 7001,
            membership = membership, store = ItemStore(),
            outbound = outbound, clock = LamportClock(),
            onStop = { error("stop should not be called") },
        )

        // Pre-register a subscriber via the responder side.
        service.subscribeResponder.handleRegister(
            Envelope(
                type = MarketFrameType.SUB_REGISTER,
                msgId = "x", from = "sub", to = selfId.value,
                lamport = 1, epoch = 0, ttl = 1,
                body = Json.encodeToJsonElement(
                    io.github.luka380.peermarket.shared.proto.SubRegisterBody.serializer(),
                    io.github.luka380.peermarket.shared.proto.SubRegisterBody("sub", "10.0.0.5", 7100),
                ),
            ),
        )

        val pub = launch { service.listItem("Telefon", 3) }

        // Wait for the LIST_ITEM envelope and inject the ack.
        withTimeout(2_000L) {
            while (outbound.sent.none { it.second.type == ShardFrameType.LIST_ITEM }) delay(20)
        }
        val (_, listEnv) = outbound.sent.first { it.second.type == ShardFrameType.LIST_ITEM }
        val body = Json.decodeFromJsonElement(ListItemBody.serializer(), listEnv.body)
        service.listItemPending.complete(listEnv.msgId, ListItemAckBody(body.itemId, accepted = true))
        pub.join()

        // Eventually a SUB_NOTIFY should be sent to the subscriber.
        withTimeout(2_000L) {
            while (outbound.sent.none { it.second.type == MarketFrameType.SUB_NOTIFY }) delay(20)
        }
        synchronized(captured) {
            assertTrue(captured.any { it.startsWith("[MARKET-LIST]") }, "captured: $captured")
        }
    }

    @Test fun `handleInbound completes pending LIST_ITEM_ACK`() = runBlocking {
        val selfId = NodeId("self")
        val outbound = FakeOut2()
        val service = CommandService(
            selfId = selfId, selfHost = "127.0.0.1", selfPort = 7001,
            membership = memSinglePrimary(selfId), store = ItemStore(),
            outbound = outbound, clock = LamportClock(),
            onStop = { error("stop should not be called") },
        )
        val msgId = "M-ACK-1"
        val deferred = service.listItemPending.register(msgId)
        service.handleInbound(
            Envelope(
                type = ShardFrameType.LIST_ITEM_ACK,
                msgId = msgId, from = "primary", to = selfId.value,
                lamport = 1, epoch = 0, ttl = 1,
                body = Json.encodeToJsonElement(
                    ListItemAckBody.serializer(),
                    ListItemAckBody(itemId = "i", accepted = true),
                ),
            ),
            from = NodeId("primary"),
        )
        val v = withTimeout(500L) { deferred.await() }
        assertTrue(v.accepted)
    }

    @Test fun `search emits MARKET-SEARCH-RESULT after gather flush`() = runBlocking {
        val selfId = NodeId("self")
        val outbound = FakeOut2()
        val service = CommandService(
            selfId = selfId, selfHost = "127.0.0.1", selfPort = 7001,
            membership = memSinglePrimary(NodeId("other")),
            store = ItemStore(),
            outbound = outbound,
            clock = LamportClock(),
            onStop = { error("stop should not be called") },
        )
        service.search("Telefon")
        // Wait for SEARCH_QUERY to go out, then inject a SEARCH_RESULT
        withTimeout(2_000L) {
            while (outbound.sent.none { it.second.type == MarketFrameType.SEARCH_QUERY }) delay(20)
        }
        val (_, q) = outbound.sent.first { it.second.type == MarketFrameType.SEARCH_QUERY }
        service.handleInbound(
            Envelope(
                type = MarketFrameType.SEARCH_RESULT,
                msgId = q.msgId, from = "other", to = selfId.value,
                lamport = 2, epoch = 1, ttl = 1,
                body = Json.encodeToJsonElement(
                    SearchResultBody.serializer(),
                    SearchResultBody(listOf(SearchResultItem("i1", "Telefon", 3, "n", 1, 5))),
                ),
            ),
            from = NodeId("other"),
        )
        // Wait for gather flush (1500 ms default) plus a tiny margin.
        delay(1_800L)
        synchronized(captured) {
            assertTrue(captured.any { it.startsWith("[MARKET-SEARCH-RESULT]") && it.contains("name:\"Telefon\"") }, "captured: $captured")
        }
    }
}
