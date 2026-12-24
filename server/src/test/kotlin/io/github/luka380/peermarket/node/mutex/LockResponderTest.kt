package io.github.luka380.peermarket.node.mutex

import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import io.github.luka380.peermarket.node.shard.ItemStore
import io.github.luka380.peermarket.node.shard.Replication
import io.github.luka380.peermarket.node.shard.StoredItem
import io.github.luka380.peermarket.shared.id.ItemId
import io.github.luka380.peermarket.shared.id.NodeId
import io.github.luka380.peermarket.shared.proto.BuyCommitBody
import io.github.luka380.peermarket.shared.proto.Envelope
import io.github.luka380.peermarket.shared.proto.LockReplyBody
import io.github.luka380.peermarket.shared.proto.LockRequestBody
import io.github.luka380.peermarket.shared.proto.MutexFrameType
import java.util.concurrent.ConcurrentLinkedQueue
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

private class FakeOut : Replication.Outbound {
    val sent = ConcurrentLinkedQueue<Pair<NodeId, Envelope>>()
    override suspend fun send(toNodeId: NodeId, envelope: Envelope) { sent += toNodeId to envelope }
}

class LockResponderTest {

    private fun seed(item: StoredItem): Pair<ItemStore, LockResponder> {
        val store = ItemStore()
        store.upsert(item)
        val out = FakeOut()
        return store to LockResponder(NodeId("self"), store, out)
    }

    private fun req(buyer: String, ts: Long, item: String = "i", qty: Int = 2): Envelope =
        Envelope(
            type = MutexFrameType.LOCK_REQUEST,
            msgId = "M-$buyer-$ts", from = buyer, to = "self",
            lamport = ts, epoch = 1, ttl = 1,
            body = Json.encodeToJsonElement(
                LockRequestBody.serializer(),
                LockRequestBody(item, buyer, ts, qty),
            ),
        )

    private fun commit(buyer: String, ts: Long, accepted: Boolean, newQty: Int): Envelope =
        Envelope(
            type = MutexFrameType.BUY_COMMIT,
            msgId = "C-$buyer-$ts", from = buyer, to = "self",
            lamport = ts + 1, epoch = 1, ttl = 1,
            body = Json.encodeToJsonElement(
                BuyCommitBody.serializer(),
                BuyCommitBody("i", buyer, ts, accepted, newQty, 1, ts + 1),
            ),
        )

    @Test fun `first LOCK_REQUEST receives an immediate LOCK_REPLY`() = runBlocking {
        val store = ItemStore()
        store.upsert(StoredItem(ItemId("i"), "Phone", 5, NodeId("owner"), 1, 10))
        val out = FakeOut()
        val responder = LockResponder(NodeId("self"), store, out)
        responder.handleLockRequest(req("A", ts = 1), NodeId("A"))
        assertEquals(1, out.sent.size)
        val reply = Json.decodeFromJsonElement(LockReplyBody.serializer(), out.sent.first().second.body)
        assertEquals(5, reply.currentQty)
        assertEquals("A", reply.buyerId)
    }

    @Test fun `second LOCK_REQUEST is queued and only released after BUY_COMMIT from first`() = runBlocking {
        val store = ItemStore()
        store.upsert(StoredItem(ItemId("i"), "Phone", 5, NodeId("owner"), 1, 10))
        val out = FakeOut()
        val responder = LockResponder(NodeId("self"), store, out)

        responder.handleLockRequest(req("A", ts = 1), NodeId("A"))      // granted
        responder.handleLockRequest(req("B", ts = 2), NodeId("B"))      // queued
        assertEquals(1, out.sent.size, "B's reply must not be sent yet")

        responder.handleBuyCommit(commit("A", ts = 1, accepted = true, newQty = 3), NodeId("A"))
        // After A commits, B's deferred reply goes out.
        assertEquals(2, out.sent.size)
        val secondReply = Json.decodeFromJsonElement(LockReplyBody.serializer(), out.sent.last().second.body)
        assertEquals("B", secondReply.buyerId)
        assertEquals(3, secondReply.currentQty, "B should observe the post-commit qty")
    }

    @Test fun `BUY_COMMIT accepted updates the store`() = runBlocking {
        val store = ItemStore()
        store.upsert(StoredItem(ItemId("i"), "Phone", 5, NodeId("owner"), 1, 10))
        val out = FakeOut()
        val responder = LockResponder(NodeId("self"), store, out)
        responder.handleLockRequest(req("A", ts = 1), NodeId("A"))
        responder.handleBuyCommit(commit("A", ts = 1, accepted = true, newQty = 3), NodeId("A"))
        assertEquals(3, store.get(ItemId("i"))!!.qty)
    }

    @Test fun `BUY_COMMIT rejected leaves store unchanged`() = runBlocking {
        val store = ItemStore()
        store.upsert(StoredItem(ItemId("i"), "Phone", 5, NodeId("owner"), 1, 10))
        val out = FakeOut()
        val responder = LockResponder(NodeId("self"), store, out)
        responder.handleLockRequest(req("A", ts = 1), NodeId("A"))
        responder.handleBuyCommit(commit("A", ts = 1, accepted = false, newQty = 5), NodeId("A"))
        assertEquals(5, store.get(ItemId("i"))!!.qty)
    }

    @Test fun `queue ordering is by (requestTs, buyerId)`() = runBlocking {
        val store = ItemStore()
        store.upsert(StoredItem(ItemId("i"), "Phone", 5, NodeId("owner"), 1, 10))
        val out = FakeOut()
        val responder = LockResponder(NodeId("self"), store, out)
        // Three requests arrive in "wrong" order — should be served by ts asc, then buyerId asc.
        responder.handleLockRequest(req("C", ts = 10), NodeId("C"))      // granted
        responder.handleLockRequest(req("B", ts = 12), NodeId("B"))      // queued (ts=12)
        responder.handleLockRequest(req("A", ts = 11), NodeId("A"))      // queued (ts=11 — earlier)

        // C commits → A wakes (earlier ts)
        responder.handleBuyCommit(commit("C", ts = 10, accepted = true, newQty = 3), NodeId("C"))
        val r1 = Json.decodeFromJsonElement(LockReplyBody.serializer(), out.sent.last().second.body)
        assertEquals("A", r1.buyerId)

        // A commits → B wakes
        responder.handleBuyCommit(commit("A", ts = 11, accepted = true, newQty = 2), NodeId("A"))
        val r2 = Json.decodeFromJsonElement(LockReplyBody.serializer(), out.sent.last().second.body)
        assertEquals("B", r2.buyerId)
    }
}
