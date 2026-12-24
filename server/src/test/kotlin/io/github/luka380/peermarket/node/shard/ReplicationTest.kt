package io.github.luka380.peermarket.node.shard

import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import io.github.luka380.peermarket.shared.id.ItemId
import io.github.luka380.peermarket.shared.id.NodeId
import io.github.luka380.peermarket.shared.proto.Envelope
import io.github.luka380.peermarket.shared.proto.ListItemBody
import io.github.luka380.peermarket.shared.proto.ReplicateAckBody
import io.github.luka380.peermarket.shared.proto.ReplicateItemBody
import io.github.luka380.peermarket.shared.proto.ShardFrameType
import io.github.luka380.peermarket.shared.shard.ShardIndex
import io.github.luka380.peermarket.shared.shard.shardOf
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

    @Test fun `anti-entropy backfills a new replica that lacks the item`() = runBlocking {
        // Owner A listed X while alone; membership later assigns the shard to [A, B].
        // B never received the item. Anti-entropy must push X to B (not to self).
        val selfId = NodeId("A")
        val itemId = "00000000-0000-7000-8000-0000000000aa"
        val shard = shardOf(ItemId(itemId))
        val store = ItemStore().apply {
            upsert(StoredItem(ItemId(itemId), "Laptop", 10, NodeId("A"), epoch = 1, lamport = 2))
        }
        val membership = ShardMembershipStore(
            ShardMembership(epoch = 5, lamport = 9, map = mapOf(shard to listOf(NodeId("A"), NodeId("B")))),
        )
        val outbound = FakeOutbound()
        val replication = Replication(selfId, membership, store, outbound, writeQuorum = 1)

        replication.antiEntropyPush()

        val pushes = outbound.sent.filter { it.second.type == ShardFrameType.REPLICATE_ITEM }
        assertEquals(1, pushes.size)
        assertEquals(NodeId("B"), pushes.first().first)
        assertTrue(outbound.sent.none { it.first == selfId })
    }

    @Test fun `anti-entropy stays silent when self is neither owner nor replica`() = runBlocking {
        // C holds a stale copy of X but is not the owner and not in the shard's replica set.
        val selfId = NodeId("C")
        val itemId = "00000000-0000-7000-8000-0000000000bb"
        val shard = shardOf(ItemId(itemId))
        val store = ItemStore().apply {
            upsert(StoredItem(ItemId(itemId), "Laptop", 10, NodeId("A"), epoch = 1, lamport = 2))
        }
        val membership = ShardMembershipStore(
            ShardMembership(epoch = 5, lamport = 9, map = mapOf(shard to listOf(NodeId("A"), NodeId("B")))),
        )
        val outbound = FakeOutbound()
        val replication = Replication(selfId, membership, store, outbound, writeQuorum = 1)

        replication.antiEntropyPush()

        assertTrue(outbound.sent.none { it.second.type == ShardFrameType.REPLICATE_ITEM })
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
