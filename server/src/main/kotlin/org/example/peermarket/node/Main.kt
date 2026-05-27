package org.example.peermarket.node

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import org.example.peermarket.node.config.ConfigLoader
import org.example.peermarket.node.config.NodeConfig
import org.example.peermarket.node.discovery.BootstrapClient
import org.example.peermarket.node.discovery.BootstrapServer
import org.example.peermarket.node.discovery.DiscoveryFacade
import org.example.peermarket.node.discovery.MdnsDiscovery
import org.example.peermarket.node.log.MarketLogger
import org.example.peermarket.node.market.CliLoop
import org.example.peermarket.node.market.CommandService
import org.example.peermarket.node.topology.FingerTable
import org.example.peermarket.node.topology.NeighborManager
import org.example.peermarket.node.topology.RingKey
import org.example.peermarket.node.transport.Heartbeat
import org.example.peermarket.node.transport.LatencyShaper
import org.example.peermarket.node.transport.LinkManager
import org.example.peermarket.node.transport.PeerAddress
import org.example.peermarket.node.transport.PeerClient
import org.example.peermarket.node.transport.PeerServer
import org.example.peermarket.node.failure.FailureDetector
import org.example.peermarket.node.failure.FailureTracker
import org.example.peermarket.node.failure.WitnessResponder
import org.example.peermarket.node.shard.Gossip
import org.example.peermarket.node.shard.InitialAssignment
import org.example.peermarket.node.shard.ItemStore
import org.example.peermarket.node.shard.MembershipUpdater
import org.example.peermarket.node.shard.ReadRepair
import org.example.peermarket.node.shard.Recruiter
import org.example.peermarket.node.shard.Replication
import org.example.peermarket.node.shard.ShardManager
import org.example.peermarket.node.shard.ShardMembershipStore
import org.example.peermarket.node.shard.TakeoverEmitter
import org.example.peermarket.shared.proto.FailureFrameType
import org.example.peermarket.shared.id.NodeId
import org.example.peermarket.shared.id.UuidV7
import org.example.peermarket.shared.proto.Envelope
import org.example.peermarket.shared.proto.FrameType
import org.example.peermarket.shared.proto.HelloBody
import org.example.peermarket.shared.proto.KnownPeer
import org.example.peermarket.shared.proto.PongBody
import org.example.peermarket.shared.proto.WelcomeBody
import org.example.peermarket.shared.time.LamportClock
import java.nio.file.Paths
import kotlin.math.ceil
import kotlin.math.log2

fun main(args: Array<String>) = runBlocking {
    // Same image acts as either node or bootstrap.
    if (args.firstOrNull() == "--bootstrap") {
        val port = args.getOrNull(1)?.toIntOrNull() ?: 7000
        BootstrapServer(port).start()
        MarketLogger.boot("bootstrap listening on $port")
        delay(Long.MAX_VALUE)
        return@runBlocking
    }

    val cfg = loadConfig(args)
    val selfId = NodeId(cfg.nodeId ?: UuidV7.newString())
    val selfRingKey = RingKey.of(selfId)
    MarketLogger.boot("nodeId=${selfId.value} ringKey=$selfRingKey listen=${cfg.listenPort}")

    val clock = LamportClock()
    val shaper = LatencyShaper(
        baseRange = cfg.latency.baseMsMin..cfg.latency.baseMsMax,
        jitter    = cfg.latency.jitterMs,
    )
    val self = FingerTable.Peer(
        nodeId = selfId, host = bestSelfHost(), port = cfg.listenPort, ringKey = selfRingKey,
    )
    val finger = FingerTable(self)
    val neighbors = NeighborManager(
        selfId = selfId,
        table = finger,
        maxNeighbors = cfg.maxNeighbors ?: defaultMaxNeighbors(estimatedSize = 8, replicas = cfg.shardReplicas),
    )

    val scope = CoroutineScope(Dispatchers.Default + SupervisorJob())
    val peerClient = PeerClient()
    val links = LinkManager(peerClient, shaper, onInbound = { env -> handleInbound(env, clock, neighbors) })

    // ---- Shard layer ----
    val membershipStore = ShardMembershipStore(
        InitialAssignment.compute(nodes = listOf(selfId), replicas = cfg.shardReplicas)
    )
    val itemStore = ItemStore()
    val outboundAdapter = object : Replication.Outbound {
        override suspend fun send(toNodeId: NodeId, envelope: Envelope) {
            val peer = finger.neighbors().firstOrNull { it.nodeId == toNodeId }
                ?: return  // unknown peer — drop quietly; gossip will fix membership
            links.send(PeerAddress(peer.nodeId.value, peer.host, peer.port), envelope)
        }
    }
    val replication = Replication(
        selfId = selfId,
        membership = membershipStore,
        store = itemStore,
        outbound = outboundAdapter,
        writeQuorum = maxOf(1, (cfg.shardReplicas + 1) / 2),
    )
    val readRepair = ReadRepair(selfId = selfId, outbound = outboundAdapter)
    val shardManager = ShardManager(
        selfId = selfId,
        membership = membershipStore,
        store = itemStore,
        replication = replication,
        readRepair = readRepair,
    )

    // ---- Failure detection ----
    val failureTracker = FailureTracker()
    val takeoverEmitter = TakeoverEmitter(selfId, itemStore)
    val witnessResponder = WitnessResponder(
        selfId = selfId,
        tracker = failureTracker,
        outbound = outboundAdapter,
        weakFailMs = cfg.weakFailMs,
    )
    val failureDetector = FailureDetector(
        selfId = selfId,
        tracker = failureTracker,
        outbound = outboundAdapter,
        peers = { finger.neighbors().map { it.nodeId } },
        weakFailMs = cfg.weakFailMs,
        strongFailMs = cfg.strongFailMs,
        onStrongFail = { deadNode ->
            val prev = membershipStore.snapshot()
            val ts = clock.tick()
            val next = MembershipUpdater.withoutNode(prev, deadNode, lamportNow = ts)
            membershipStore.merge(next)
            takeoverEmitter.emit(prev, next, deadNode)

            // Recruit a replacement from survivors.
            val survivors = (finger.neighbors().map { it.nodeId } + selfId).filter { it != deadNode }
            val refilled = Recruiter.refill(
                snapshot = membershipStore.snapshot(),
                knownNodes = survivors,
                targetReplicas = cfg.shardReplicas,
                lamportNow = clock.tick(),
            )
            membershipStore.merge(refilled)

            finger.remove(deadNode)

            // Gossip the updated membership.
            val gossipBody = Gossip.encodeFull(membershipStore, selfId)
            for (p in finger.neighbors()) {
                outboundAdapter.send(
                    p.nodeId,
                    Gossip.envelopeFor(
                        selfId = selfId,
                        toNodeId = p.nodeId,
                        body = gossipBody,
                        lamport = clock.tick(),
                        epoch = membershipStore.snapshot().epoch,
                    ),
                )
            }
        },
    )

    // Forward-declared via array so the PeerServer lambda can close over it;
    // assigned below after server + mdns are both constructed.
    val commandServiceRef = arrayOfNulls<CommandService>(1)

    val server = PeerServer(listenPort = cfg.listenPort) { env, reply ->
        when (env.type) {
            FrameType.HELLO -> {
                val body = Json.decodeFromJsonElement(HelloBody.serializer(), env.body)
                val incoming = FingerTable.Peer(
                    nodeId = NodeId(body.nodeId),
                    host = body.listenHost,
                    port = body.listenPort,
                    ringKey = body.ringKey,
                )
                neighbors.observe(incoming)
                clock.observe(env.lamport)
                failureDetector.recordSeen(NodeId(env.from))
                val w = WelcomeBody(
                    nodeId = selfId.value,
                    listenHost = bestSelfHost(),
                    listenPort = cfg.listenPort,
                    ringKey = selfRingKey,
                    knownPeers = finger.neighbors().map {
                        KnownPeer(it.nodeId.value, it.host, it.port, it.ringKey)
                    },
                )
                reply(
                    Envelope(
                        type = FrameType.WELCOME,
                        msgId = UuidV7.newString(),
                        from = selfId.value,
                        to = body.nodeId,
                        lamport = clock.tick(),
                        epoch = 0, ttl = 1,
                        body = Json.encodeToJsonElement(WelcomeBody.serializer(), w),
                    )
                )
            }
            FrameType.PING -> {
                clock.observe(env.lamport)
                failureDetector.recordSeen(NodeId(env.from))
                reply(
                    Envelope(
                        type = FrameType.PONG,
                        msgId = UuidV7.newString(),
                        from = selfId.value, to = env.from,
                        lamport = clock.tick(), epoch = 0, ttl = 1,
                        body = Json.encodeToJsonElement(
                            PongBody.serializer(),
                            PongBody(seq = 0, observedLamport = env.lamport),
                        ),
                    )
                )
            }
            else -> {
                val from = NodeId(env.from)
                failureDetector.recordSeen(from)
                when (env.type) {
                    FailureFrameType.WITNESS_REQUEST -> witnessResponder.handle(env, from)
                    FailureFrameType.WITNESS_REPLY   -> failureDetector.handleWitnessReply(env)
                    else -> {
                        val cs = commandServiceRef[0]
                        when {
                            cs != null && cs.handleInbound(env, from) -> {} // consumed
                            shardManager.handle(env, replyTo = from) -> {} // consumed
                            else -> handleInbound(env, clock, neighbors)
                        }
                    }
                }
            }
        }
    }
    server.start()

    val mdns = MdnsDiscovery().also { it.start(); it.advertise(selfId.value, cfg.listenPort) }

    // ---- Market commands ----
    val commandService = CommandService(
        selfId = selfId,
        selfHost = bestSelfHost(),
        selfPort = cfg.listenPort,
        membership = membershipStore,
        store = itemStore,
        outbound = outboundAdapter,
        clock = clock,
        onStop = {
            MarketLogger.boot("stop received, shutting down")
            runCatching { links.closeAll() }
            runCatching { peerClient.close() }
            runCatching { server.stop() }
            runCatching { mdns.stop() }
            kotlin.system.exitProcess(0)
            error("unreachable")
        },
    )
    commandServiceRef[0] = commandService

    // ---- Control channel for the GUI ----
    org.example.peermarket.node.control.ControlSink.install()
    val controlServer = org.example.peermarket.node.control.ControlServer(
        listenPort = cfg.controlPort,
        service = commandService,
        finger = finger,
        store = itemStore,
        shaper = shaper,
        onKill = {
            MarketLogger.boot("control: KILL — exiting")
            runCatching { links.closeAll() }
            runCatching { peerClient.close() }
            runCatching { server.stop() }
            runCatching { mdns.stop() }
            kotlin.system.exitProcess(0)
            error("unreachable")
        },
    )
    controlServer.start()

    val discovery = DiscoveryFacade(cfg, mdns, BootstrapClient(cfg.bootstrap.host, cfg.bootstrap.port))
    discovery.registerWithBootstrap(selfId.value, bestSelfHost(), cfg.listenPort)

    val seed = discovery.findSeed(selfId.value)
    if (seed != null) {
        val peer = PeerAddress(seed.nodeId, seed.host, seed.port)
        links.connect(peer)
        val hello = HelloBody(
            nodeId = selfId.value,
            listenHost = bestSelfHost(),
            listenPort = cfg.listenPort,
            ringKey = selfRingKey,
        )
        links.send(
            peer,
            Envelope(
                type = FrameType.HELLO,
                msgId = UuidV7.newString(),
                from = selfId.value, to = seed.nodeId,
                lamport = clock.tick(), epoch = 0, ttl = 1,
                body = Json.encodeToJsonElement(HelloBody.serializer(), hello),
            ),
        )
    } else {
        MarketLogger.neighbors(selfId, emptyList())
    }

    Heartbeat(
        scope = scope,
        periodMs = 1_000L,
        selfNodeId = selfId.value,
        send = { peer, env -> links.send(peer, env) },
        peersSnapshot = {
            finger.neighbors().map { PeerAddress(it.nodeId.value, it.host, it.port) }
        },
        currentLamport = { clock.now() },
        currentEpoch = { 0L },
    ).start()
    failureDetector.start(scope)

    // ---- CLI loop ----
    CliLoop(commandService, scope).start()

    awaitShutdown()
}

private fun loadConfig(args: Array<String>): NodeConfig {
    val envArg = args.firstOrNull { it.endsWith(".env") }
    val envPath = envArg?.let { Paths.get(it) }
    return ConfigLoader.load(envFile = envPath, processEnv = System.getenv())
}

private suspend fun handleInbound(
    env: Envelope,
    clock: LamportClock,
    neighbors: NeighborManager,
) {
    clock.observe(env.lamport)
    if (env.type == FrameType.WELCOME) {
        val w = Json.decodeFromJsonElement(WelcomeBody.serializer(), env.body)
        neighbors.observe(
            FingerTable.Peer(
                nodeId = NodeId(w.nodeId),
                host = w.listenHost,
                port = w.listenPort,
                ringKey = w.ringKey,
            )
        )
        w.knownPeers.forEach { kp ->
            neighbors.observe(
                FingerTable.Peer(
                    nodeId = NodeId(kp.nodeId), host = kp.host, port = kp.port, ringKey = kp.ringKey,
                )
            )
        }
    }
}

private fun bestSelfHost(): String =
    runCatching { java.net.InetAddress.getLocalHost().hostAddress }.getOrDefault("127.0.0.1")

private fun defaultMaxNeighbors(estimatedSize: Int, replicas: Int): Int =
    (2 * ceil(log2(estimatedSize.coerceAtLeast(2).toDouble())).toInt()) + replicas

private suspend fun awaitShutdown() {
    val stop = java.util.concurrent.CountDownLatch(1)
    Runtime.getRuntime().addShutdownHook(Thread { stop.countDown() })
    while (stop.count > 0) {
        delay(500)
    }
}
