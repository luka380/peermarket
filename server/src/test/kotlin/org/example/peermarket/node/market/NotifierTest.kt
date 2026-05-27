package org.example.peermarket.node.market

import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import org.example.peermarket.node.shard.Replication
import org.example.peermarket.node.transport.PeerAddress
import org.example.peermarket.shared.id.ItemId
import org.example.peermarket.shared.id.NodeId
import org.example.peermarket.shared.proto.Envelope
import org.example.peermarket.shared.proto.MarketFrameType
import org.example.peermarket.shared.proto.SubNotifyBody
import org.example.peermarket.shared.time.LamportClock
import java.util.concurrent.ConcurrentLinkedQueue
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

private class FakeOutNotif : Replication.Outbound {
    val sent = ConcurrentLinkedQueue<Pair<NodeId, Envelope>>()
    override suspend fun send(toNodeId: NodeId, envelope: Envelope) { sent += toNodeId to envelope }
}

class NotifierTest {

    @Test fun `notifyListed sends SUB_NOTIFY to every subscriber`() = runBlocking {
        val store = SubscriptionStore()
        store.add(PeerAddress("sA", "1.1.1.1", 7001))
        store.add(PeerAddress("sB", "1.1.1.2", 7001))
        val outbound = FakeOutNotif()
        val notifier = Notifier(NodeId("publisher"), outbound, store, LamportClock())

        notifier.notifyListed(ItemId("item-1"))

        assertEquals(2, outbound.sent.size)
        assertTrue(outbound.sent.all { it.second.type == MarketFrameType.SUB_NOTIFY })
        for ((_, env) in outbound.sent) {
            val body = Json.decodeFromJsonElement(SubNotifyBody.serializer(), env.body)
            assertEquals("publisher", body.publisherId)
            assertEquals("item-1", body.itemId)
        }
    }
}
