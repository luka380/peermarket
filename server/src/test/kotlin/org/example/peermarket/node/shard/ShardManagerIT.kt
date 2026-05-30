package org.example.peermarket.node.shard

import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.example.peermarket.node.transport.LatencyShaper
import org.example.peermarket.node.transport.LinkManager
import org.example.peermarket.node.transport.PeerAddress
import org.example.peermarket.node.transport.PeerClient
import org.example.peermarket.node.transport.PeerServer
import org.example.peermarket.shared.id.ItemId
import org.example.peermarket.shared.id.NodeId
import org.example.peermarket.shared.id.UuidV7
import org.example.peermarket.shared.proto.Envelope
import org.example.peermarket.shared.proto.ListItemBody
import org.example.peermarket.shared.shard.shardOf
import java.net.ServerSocket
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals

class ShardManagerIT {

    private fun freePort(): Int = ServerSocket(0).use { it.localPort }

    private val servers = mutableListOf<PeerServer>()
    private val clients = mutableListOf<PeerClient>()
    private val managers = mutableListOf<LinkManager>()

    @AfterTest fun teardown() = runBlocking {
        managers.forEach { it.closeAll() }
        clients.forEach { it.close() }
        servers.forEach { it.stop() }
    }

    @Test fun `LIST_ITEM at primary replicates to follower`() = runBlocking {
        val portA = freePort()
        val portB = freePort()
        val idA = NodeId("nodeA")
        val idB = NodeId("nodeB")

        // Choose an itemId whose shard is the one we configure.
        val itemId = UuidV7.newString()
        val targetShard = shardOf(ItemId(itemId))

        val storeA = ItemStore()
        val storeB = ItemStore()
        val mem = ShardMembership(
            epoch = 1, lamport = 0,
            map = mapOf(targetShard to listOf(idA, idB)),
        )
        val memA = ShardMembershipStore(mem)
        val memB = ShardMembershipStore(mem)
        val shaper = LatencyShaper(seed = 1L, baseRange = { 0..0 }, jitter = { 0 })

        val clientA = PeerClient().also(clients::add)
        val clientB = PeerClient().also(clients::add)

        // Forward declare so we can capture in the outbound adapters.
        var lmA: LinkManager? = null
        var lmB: LinkManager? = null
        val outA = object : Replication.Outbound {
            override suspend fun send(toNodeId: NodeId, envelope: Envelope) {
                if (toNodeId == idB) lmA!!.send(PeerAddress(idB.value, "127.0.0.1", portB), envelope)
            }
        }
        val outB = object : Replication.Outbound {
            override suspend fun send(toNodeId: NodeId, envelope: Envelope) {
                if (toNodeId == idA) lmB!!.send(PeerAddress(idA.value, "127.0.0.1", portA), envelope)
            }
        }

        val repA = Replication(selfId = idA, membership = memA, store = storeA, outbound = outA, writeQuorum = 2)
        val repB = Replication(selfId = idB, membership = memB, store = storeB, outbound = outB, writeQuorum = 1)
        val smA = ShardManager(idA, memA, storeA, repA, ReadRepair(idA, outA))
        val smB = ShardManager(idB, memB, storeB, repB, ReadRepair(idB, outB))

        val serverA = PeerServer(portA) { env, _ -> smA.handle(env, replyTo = NodeId(env.from)) }.also(servers::add)
        val serverB = PeerServer(portB) { env, _ -> smB.handle(env, replyTo = NodeId(env.from)) }.also(servers::add)
        serverA.start(); serverB.start()

        // Each LinkManager dispatches inbound to its own shard manager so REPLICATE_ACK
        // travels back from B to A and gets processed.
        lmA = LinkManager(clientA, shaper, onInbound = { env -> smA.handle(env, replyTo = NodeId(env.from)) })
            .also(managers::add)
        lmB = LinkManager(clientB, shaper, onInbound = { env -> smB.handle(env, replyTo = NodeId(env.from)) })
            .also(managers::add)

        lmA!!.connect(PeerAddress(idB.value, "127.0.0.1", portB))
        lmB!!.connect(PeerAddress(idA.value, "127.0.0.1", portA))
        delay(150)

        // Drive a LIST_ITEM at A's primary path directly.
        repA.handleListItem(
            ListItemBody(
                itemId = itemId, name = "Brz Telefon", qty = 5,
                ownerId = idA.value, epoch = 1, lamport = 1,
            ),
            replyTo = idA,
            origMsgId = "test-msg-1",
        )

        // Wait until B's store has the item (REPLICATE_ITEM was delivered).
        withTimeout(5_000) {
            while (storeB.get(ItemId(itemId)) == null) delay(50)
        }
        assertEquals(5, storeA.get(ItemId(itemId))!!.qty)
        assertEquals(5, storeB.get(ItemId(itemId))!!.qty)
    }
}
