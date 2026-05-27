package org.example.peermarket.node.shard

import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.example.peermarket.shared.id.ItemId
import org.example.peermarket.shared.id.NodeId
import org.example.peermarket.shared.proto.Envelope
import org.example.peermarket.shared.proto.ListItemBody
import org.example.peermarket.shared.proto.ReplicateAckBody
import org.example.peermarket.shared.proto.ReplicateItemBody
import org.example.peermarket.shared.proto.ShardFrameType
import org.example.peermarket.shared.shard.ShardIndex
import org.example.peermarket.shared.shard.shardOf
import java.util.concurrent.ConcurrentLinkedQueue
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Thread-safe in-memory "outbound" that records sent envelopes. */
private class FakeOutbound : Replication.Outbound {
    val sent = ConcurrentLinkedQueue<Pair<NodeId, Envelope>>()
    override suspend fun send(toNodeId: NodeId, envelope: Envelope) { sent += toNodeId to envelope }
}

class ReplicationTest {

    @Test fun `primary persists locally and asks followers to replicate`() = runBlocking {
        val selfId = NodeId("primary")
        val itemId = "00000000-0000-7000-8000-000000000000"
        val targetShard = shardOf(ItemId(itemId))
        val members = listOf(selfId, NodeId("f1"), NodeId("f2"))
        val membership = ShardMembershipStore(
            ShardMembership(epoch = 1, lamport = 1, map = mapOf(targetShard to members))
        )
        val store = ItemStore()
        val outbound = FakeOutbound()

        val replication = Replication(
            selfId = selfId,
            membership = membership,
            store = store,
            outbound = outbound,
            writeQuorum = 2,                  // ceil(R/2) = 2 for R=3
        )

        val ack = async {
            replication.handleListItem(
                ListItemBody(
                    itemId = itemId,
                    name = "Brz Telefon",
                    qty = 5,
                    ownerId = "originator",
                    epoch = 1,
                    lamport = 10,
                ),
                replyTo = NodeId("originator"),
                origMsgId = "test-msg-1",
            )
        }

        // Wait for the primary to fan out REPLICATE_ITEM to followers.
        eventually(5_000) {
            outbound.sent.count { it.second.type == ShardFrameType.REPLICATE_ITEM } >= 2
        }
        // Inject REPLICATE_ACK from one follower (quorum target is 1 ack beyond self).
        replication.handleReplicateAck(
            ReplicateAckBody(itemId = itemId, epoch = 1, lamport = 10)
        )

        val final = withTimeout(5_000) { ack.await() }
        assertEquals(true, final.accepted)
        assertEquals(5, store.get(ItemId(itemId))!!.qty)
        assertTrue(outbound.sent.any { it.second.type == ShardFrameType.REPLICATE_ITEM })
        assertTrue(outbound.sent.any { it.second.type == ShardFrameType.LIST_ITEM_ACK })
    }

    @Test fun `follower upserts and acks on REPLICATE_ITEM`() = runBlocking {
        val selfId = NodeId("follower")
        val store = ItemStore()
        val outbound = FakeOutbound()
        val membership = ShardMembershipStore(
            ShardMembership(epoch = 1, lamport = 1, map = mapOf(ShardIndex(0) to listOf(NodeId("primary"), selfId)))
        )

        val replication = Replication(
            selfId = selfId,
            membership = membership,
            store = store,
            outbound = outbound,
            writeQuorum = 1,
        )

        replication.handleReplicateItem(
            ReplicateItemBody(
                itemId = "i",
                name = "x", qty = 1, ownerId = "primary", epoch = 1, lamport = 5,
            ),
            from = NodeId("primary"),
        )

        assertEquals(1, store.get(ItemId("i"))!!.qty)
        assertTrue(outbound.sent.any { it.second.type == ShardFrameType.REPLICATE_ACK })
    }

    @Test fun `non-primary rejects the write`() = runBlocking {
        val selfId = NodeId("follower")
        val itemId = "00000000-0000-7000-8000-000000000001"
        val targetShard = shardOf(ItemId(itemId))
        val membership = ShardMembershipStore(
            ShardMembership(
                epoch = 1, lamport = 1,
                map = mapOf(targetShard to listOf(NodeId("primary"), selfId)),
            ),
        )
        val replication = Replication(
            selfId = selfId, membership = membership,
            store = ItemStore(), outbound = FakeOutbound(),
            writeQuorum = 2,
        )
        val ack = replication.handleListItem(
            ListItemBody(itemId = itemId, name = "x", qty = 1, ownerId = "o", epoch = 1, lamport = 1),
            replyTo = NodeId("originator"),
            origMsgId = "test-msg-2",
        )
        assertEquals(false, ack.accepted)
        assertEquals("not_primary", ack.reason)
    }

    @Test fun `single-replica write completes without followers`() = runBlocking {
        val selfId = NodeId("primary")
        val itemId = "00000000-0000-7000-8000-000000000002"
        val targetShard = shardOf(ItemId(itemId))
        val membership = ShardMembershipStore(
            ShardMembership(epoch = 1, lamport = 1, map = mapOf(targetShard to listOf(selfId))),
        )
        val store = ItemStore()
        val replication = Replication(
            selfId = selfId, membership = membership, store = store,
            outbound = FakeOutbound(), writeQuorum = 1,
        )
        val ack = replication.handleListItem(
            ListItemBody(itemId = itemId, name = "x", qty = 9, ownerId = "o", epoch = 1, lamport = 1),
            replyTo = NodeId("originator"),
            origMsgId = "test-msg-3",
        )
        assertEquals(true, ack.accepted)
        assertEquals(9, store.get(ItemId(itemId))!!.qty)
    }
}

private suspend fun eventually(timeoutMs: Long, block: () -> Boolean) {
    val deadline = System.currentTimeMillis() + timeoutMs
    while (!block()) {
        if (System.currentTimeMillis() > deadline) error("timed out waiting")
        delay(20)
    }
}
