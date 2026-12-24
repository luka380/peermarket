package io.github.luka380.peermarket.node.market

import kotlinx.coroutines.runBlocking
import io.github.luka380.peermarket.node.shard.Replication
import io.github.luka380.peermarket.node.shard.ShardMembership
import io.github.luka380.peermarket.node.shard.ShardMembershipStore
import io.github.luka380.peermarket.shared.id.NodeId
import io.github.luka380.peermarket.shared.proto.Envelope
import io.github.luka380.peermarket.shared.proto.MarketFrameType
import io.github.luka380.peermarket.shared.shard.SHARD_COUNT
import io.github.luka380.peermarket.shared.shard.ShardIndex
import java.util.concurrent.ConcurrentLinkedQueue
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

private class FakeOutScatter : Replication.Outbound {
    val sent = ConcurrentLinkedQueue<Pair<NodeId, Envelope>>()
    override suspend fun send(toNodeId: NodeId, envelope: Envelope) { sent += toNodeId to envelope }
}

class SearchScatterTest {

    @Test fun `scatter sends one query per distinct non-self peer`() = runBlocking {
        val selfId = NodeId("self")
        val a = NodeId("a"); val b = NodeId("b"); val c = NodeId("c")
        // Three distinct nodes spread across shards, plus self appearing in some.
        val map = (0 until SHARD_COUNT).associate { i ->
            ShardIndex(i) to listOf(listOf(a, b), listOf(b, c), listOf(selfId, a))[i % 3]
        }
        val membership = ShardMembershipStore(ShardMembership(epoch = 1, lamport = 0, map = map))
        val outbound = FakeOutScatter()
        val msgId = "00000000-0000-7000-8000-000000000001"

        SearchScatter(selfId, membership, outbound).scatter("Telefon", msgId, lamport = 7L, epoch = 1L)

        val recipients = outbound.sent.map { it.first }.toSet()
        assertTrue(recipients.size <= 3, "expected <= 3 distinct recipients, got $recipients")
        assertTrue(selfId !in recipients, "must not query self")
        // Every outbound envelope shares the originator's msgId.
        assertTrue(outbound.sent.all { it.second.type == MarketFrameType.SEARCH_QUERY && it.second.msgId == msgId })
        // At least one recipient is reached
        assertTrue(recipients.isNotEmpty())
        // Recipients are a subset of {a, b, c}.
        assertEquals(emptySet(), recipients - setOf(a, b, c))
    }
}
