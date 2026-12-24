package io.github.luka380.peermarket.node.shard

import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import io.github.luka380.peermarket.shared.id.ItemId
import io.github.luka380.peermarket.shared.id.NodeId
import io.github.luka380.peermarket.shared.proto.Envelope
import io.github.luka380.peermarket.shared.proto.ReplicateItemBody
import io.github.luka380.peermarket.shared.proto.ShardFrameType
import java.util.concurrent.ConcurrentLinkedQueue
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

private class FakeRepairOutbound : Replication.Outbound {
    val sent = ConcurrentLinkedQueue<Pair<NodeId, Envelope>>()
    override suspend fun send(toNodeId: NodeId, envelope: Envelope) { sent += toNodeId to envelope }
}

class ReadRepairTest {

    @Test fun `staler peer triggers replicate from fresher copy`() = runBlocking {
        val fresh = StoredItem(ItemId("i"), "x", 9, NodeId("a"), epoch = 2, lamport = 50)
        val stale = StoredItem(ItemId("i"), "x", 5, NodeId("a"), epoch = 1, lamport = 99)

        val outbound = FakeRepairOutbound()
        ReadRepair(selfId = NodeId("self"), outbound = outbound).repairIfNeeded(
            local = fresh, observed = stale, observedFrom = NodeId("p"),
        )
        assertEquals(1, outbound.sent.size)
        val (_, env) = outbound.sent.first()
        assertEquals(ShardFrameType.REPLICATE_ITEM, env.type)
        val body = Json.decodeFromJsonElement(ReplicateItemBody.serializer(), env.body)
        assertEquals(9, body.qty)
    }

    @Test fun `no repair when versions agree`() = runBlocking {
        val v = StoredItem(ItemId("i"), "x", 9, NodeId("a"), epoch = 2, lamport = 50)
        val outbound = FakeRepairOutbound()
        ReadRepair(selfId = NodeId("self"), outbound = outbound).repairIfNeeded(
            local = v, observed = v, observedFrom = NodeId("p"),
        )
        assertTrue(outbound.sent.isEmpty())
    }
}
