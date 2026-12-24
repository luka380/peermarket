package io.github.luka380.peermarket.node.market

import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import io.github.luka380.peermarket.node.log.MarketLogger
import io.github.luka380.peermarket.node.shard.ItemStore
import io.github.luka380.peermarket.node.shard.ReadRepair
import io.github.luka380.peermarket.node.shard.Replication
import io.github.luka380.peermarket.node.shard.ShardManager
import io.github.luka380.peermarket.node.shard.ShardMembership
import io.github.luka380.peermarket.node.shard.ShardMembershipStore
import io.github.luka380.peermarket.node.transport.LatencyShaper
import io.github.luka380.peermarket.node.transport.LinkManager
import io.github.luka380.peermarket.node.transport.PeerAddress
import io.github.luka380.peermarket.node.transport.PeerClient
import io.github.luka380.peermarket.node.transport.PeerServer
import io.github.luka380.peermarket.shared.id.ItemId
import io.github.luka380.peermarket.shared.id.NodeId
import io.github.luka380.peermarket.shared.proto.Envelope
import io.github.luka380.peermarket.shared.shard.SHARD_COUNT
import io.github.luka380.peermarket.shared.shard.ShardIndex
import io.github.luka380.peermarket.shared.shard.shardOf
import io.github.luka380.peermarket.shared.time.LamportClock
import java.net.ServerSocket
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * Late-binding outbound so it can be configured after objects that reference it are constructed.
 */
private class RoutingOutbound : Replication.Outbound {
    var delegate: Replication.Outbound? = null
    override suspend fun send(toNodeId: NodeId, envelope: Envelope) {
        delegate!!.send(toNodeId, envelope)
    }
}

class MarketEndToEndIT {

    private fun freePort(): Int = ServerSocket(0).use { it.localPort }

    private val servers = mutableListOf<PeerServer>()
    private val clients = mutableListOf<PeerClient>()
    private val managers = mutableListOf<LinkManager>()

    private val captured = CopyOnWriteArrayList<String>()

    @BeforeTest fun installSink() {
        captured.clear()
        MarketLogger.sink = { captured.add(it); println(it) }
    }

    @AfterTest fun teardown() = runBlocking {
        MarketLogger.sink = ::println
        managers.forEach { it.closeAll() }
        clients.forEach { it.close() }
        servers.forEach { it.stop() }
    }

    @Test fun `list at A then search at B finds the item`() = runBlocking {
        val portA = freePort()
        val portB = freePort()
        val idA = NodeId("nodeA")
        val idB = NodeId("nodeB")

        // Membership: every shard primary = A, follower = B.
        val mem = ShardMembership(
            epoch = 1, lamport = 0,
            map = (0 until SHARD_COUNT).associate { ShardIndex(it) to listOf(idA, idB) },
        )
        val memA = ShardMembershipStore(mem)
        val memB = ShardMembershipStore(mem)
        val storeA = ItemStore()
        val storeB = ItemStore()
        val shaper = LatencyShaper(seed = 1L, baseRange = { 0..0 }, jitter = { 0 })

        val clientA = PeerClient().also(clients::add)
        val clientB = PeerClient().also(clients::add)

        // Late-binding outbound wrappers — delegates wired after all components constructed.
        val outA = RoutingOutbound()
        val outB = RoutingOutbound()

        val clockA = LamportClock()
        val clockB = LamportClock()

        val repA = Replication(idA, memA, storeA, outA, writeQuorum = 2)
        val repB = Replication(idB, memB, storeB, outB, writeQuorum = 1)
        val smA = ShardManager(idA, memA, storeA, repA, ReadRepair(idA, outA))
        val smB = ShardManager(idB, memB, storeB, repB, ReadRepair(idB, outB))

        val csA = CommandService(
            selfId = idA, selfHost = "127.0.0.1", selfPort = portA,
            membership = memA, store = storeA, outbound = outA, clock = clockA,
            onStop = { error("unused") },
        )
        val csB = CommandService(
            selfId = idB, selfHost = "127.0.0.1", selfPort = portB,
            membership = memB, store = storeB, outbound = outB, clock = clockB,
            onStop = { error("unused") },
        )

        // Servers route inbound: try market first, then shard manager.
        val serverA = PeerServer(portA) { env, _ ->
            val from = NodeId(env.from)
            if (!csA.handleInbound(env, from)) smA.handle(env, replyTo = from)
        }.also(servers::add)
        val serverB = PeerServer(portB) { env, _ ->
            val from = NodeId(env.from)
            if (!csB.handleInbound(env, from)) smB.handle(env, replyTo = from)
        }.also(servers::add)
        serverA.start(); serverB.start()

        // LinkManagers route inbound to the right node's handler stack.
        var lmA: LinkManager? = null
        var lmB: LinkManager? = null
        lmA = LinkManager(clientA, shaper, onInbound = { env ->
            val from = NodeId(env.from)
            if (!csA.handleInbound(env, from)) smA.handle(env, replyTo = from)
        }).also(managers::add)
        lmB = LinkManager(clientB, shaper, onInbound = { env ->
            val from = NodeId(env.from)
            if (!csB.handleInbound(env, from)) smB.handle(env, replyTo = from)
        }).also(managers::add)

        // Wire outbound routing now that lmA/lmB are constructed.
        // Self-messages (idA -> idA, idB -> idB) are dispatched in-process to avoid
        // requiring a session to self.
        outA.delegate = object : Replication.Outbound {
            override suspend fun send(toNodeId: NodeId, envelope: Envelope) {
                when (toNodeId) {
                    idA -> {
                        val from = NodeId(envelope.from)
                        if (!csA.handleInbound(envelope, from)) smA.handle(envelope, replyTo = from)
                    }
                    idB -> lmA!!.send(PeerAddress(idB.value, "127.0.0.1", portB), envelope)
                }
            }
        }
        outB.delegate = object : Replication.Outbound {
            override suspend fun send(toNodeId: NodeId, envelope: Envelope) {
                when (toNodeId) {
                    idA -> lmB!!.send(PeerAddress(idA.value, "127.0.0.1", portA), envelope)
                    idB -> {
                        val from = NodeId(envelope.from)
                        if (!csB.handleInbound(envelope, from)) smB.handle(envelope, replyTo = from)
                    }
                }
            }
        }

        lmA!!.connect(PeerAddress(idB.value, "127.0.0.1", portB))
        lmB!!.connect(PeerAddress(idA.value, "127.0.0.1", portA))
        delay(150)

        // 1. List on A (synchronous wait).
        val ack = withTimeout(5_000L) { csA.listItem("Brz Telefon", 5) }
        assertTrue(ack.accepted, "list_item failed: $ack")
        assertTrue(captured.any { it.startsWith("[MARKET-LIST]") }, "expected [MARKET-LIST]")

        // 2. Wait for replication so B has the item locally.
        @Suppress("UNUSED_VARIABLE")
        val targetShard = shardOf(ItemId(ack.itemId))
        withTimeout(5_000L) {
            while (storeB.get(ItemId(ack.itemId)) == null) delay(50)
        }

        // 3. Search on B.
        csB.search("Telefon")
        // Gather flush is 1500ms; wait a margin.
        delay(2_000L)

        assertTrue(
            captured.any { it.startsWith("[MARKET-SEARCH-RESULT]") && it.contains("name:\"Brz Telefon\"") },
            "expected [MARKET-SEARCH-RESULT]; captured=$captured",
        )
    }
}
