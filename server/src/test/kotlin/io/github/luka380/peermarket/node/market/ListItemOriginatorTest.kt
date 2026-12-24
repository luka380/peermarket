package io.github.luka380.peermarket.node.market

import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import io.github.luka380.peermarket.node.log.MarketLogger
import io.github.luka380.peermarket.node.shard.Replication
import io.github.luka380.peermarket.node.shard.ShardMembership
import io.github.luka380.peermarket.node.shard.ShardMembershipStore
import io.github.luka380.peermarket.shared.id.NodeId
import io.github.luka380.peermarket.shared.proto.Envelope
import io.github.luka380.peermarket.shared.proto.ListItemAckBody
import io.github.luka380.peermarket.shared.proto.ListItemBody
import io.github.luka380.peermarket.shared.proto.ShardFrameType
import io.github.luka380.peermarket.shared.shard.SHARD_COUNT
import io.github.luka380.peermarket.shared.shard.ShardIndex
import io.github.luka380.peermarket.shared.time.LamportClock
import java.util.concurrent.ConcurrentLinkedQueue
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

private class FakeOut : Replication.Outbound {
    val sent = ConcurrentLinkedQueue<Pair<NodeId, Envelope>>()
    override suspend fun send(toNodeId: NodeId, envelope: Envelope) { sent += toNodeId to envelope }
}

class ListItemOriginatorTest {

    private val captured = mutableListOf<String>()
    @BeforeTest fun install() { MarketLogger.sink = { captured.add(it) } }
    @AfterTest  fun restore() { MarketLogger.sink = ::println; captured.clear() }

    private fun memWithSinglePrimary(p: NodeId): ShardMembershipStore {
        val map = (0 until SHARD_COUNT).associate { ShardIndex(it) to listOf(p) }
        return ShardMembershipStore(ShardMembership(epoch = 1, lamport = 0, map = map))
    }

    @Test fun `publish emits MARKET-LIST on successful ack`() = runBlocking {
        val selfId = NodeId("self"); val primaryId = NodeId("primary")
        val outbound = FakeOut(); val clock = LamportClock()
        val pending = OriginatorPending<ListItemAckBody>()
        val orig = ListItemOriginator(selfId, memWithSinglePrimary(primaryId), outbound, clock, pending, 1_500L)

        val pub = launch { orig.publish("Brz Telefon", 3) }
        withTimeout(1_500L) { while (outbound.sent.isEmpty()) delay(20) }
        val (to, env) = outbound.sent.first()
        assertEquals(primaryId, to)
        assertEquals(ShardFrameType.LIST_ITEM, env.type)
        val body = Json.decodeFromJsonElement(ListItemBody.serializer(), env.body)
        pending.complete(env.msgId, ListItemAckBody(body.itemId, accepted = true))
        pub.join()

        assertTrue(
            captured.any { it.startsWith("[MARKET-LIST] item_id:") && it.contains("name:\"Brz Telefon\"") && it.contains("qty:3") },
            "captured was $captured",
        )
    }

    @Test fun `publish does not emit MARKET-LIST on failed ack`() = runBlocking {
        val selfId = NodeId("self")
        val outbound = FakeOut(); val clock = LamportClock()
        val pending = OriginatorPending<ListItemAckBody>()
        val orig = ListItemOriginator(selfId, memWithSinglePrimary(NodeId("primary")), outbound, clock, pending, 1_500L)

        val pub = launch { orig.publish("Telefon", 3) }
        withTimeout(1_500L) { while (outbound.sent.isEmpty()) delay(20) }
        val env = outbound.sent.first().second
        pending.complete(env.msgId, ListItemAckBody("x", accepted = false, reason = "quorum_failed"))
        pub.join()
        assertTrue(captured.none { it.startsWith("[MARKET-LIST]") })
    }
}
