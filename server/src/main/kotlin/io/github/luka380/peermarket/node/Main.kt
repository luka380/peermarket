package io.github.luka380.peermarket.node

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import io.github.luka380.peermarket.node.config.ConfigLoader
import io.github.luka380.peermarket.node.config.NodeConfig
import io.github.luka380.peermarket.node.discovery.BootstrapClient
import io.github.luka380.peermarket.node.discovery.BootstrapServer
import io.github.luka380.peermarket.node.discovery.MdnsDiscovery
import io.github.luka380.peermarket.node.log.MarketLogger
import io.github.luka380.peermarket.node.market.CliLoop
import io.github.luka380.peermarket.node.market.CommandService
import io.github.luka380.peermarket.node.topology.FingerTable
import io.github.luka380.peermarket.node.topology.NeighborManager
import io.github.luka380.peermarket.node.topology.RingKey
import io.github.luka380.peermarket.node.transport.Heartbeat
import io.github.luka380.peermarket.node.transport.LatencyShaper
import io.github.luka380.peermarket.node.transport.LinkManager
import io.github.luka380.peermarket.node.transport.PeerAddress
import io.github.luka380.peermarket.node.transport.PeerClient
import io.github.luka380.peermarket.node.transport.PeerServer
import io.github.luka380.peermarket.node.failure.FailureDetector
import io.github.luka380.peermarket.node.failure.FailureTracker
import io.github.luka380.peermarket.node.failure.WitnessResponder
import io.github.luka380.peermarket.node.shard.Gossip
import io.github.luka380.peermarket.node.shard.InitialAssignment
import io.github.luka380.peermarket.node.shard.ItemStore
import io.github.luka380.peermarket.node.shard.MembershipUpdater
import io.github.luka380.peermarket.node.shard.ReadRepair
import io.github.luka380.peermarket.node.shard.Recruiter
import io.github.luka380.peermarket.node.shard.Replication
import io.github.luka380.peermarket.node.shard.ShardManager
import io.github.luka380.peermarket.node.shard.ShardMembershipStore
import io.github.luka380.peermarket.node.shard.TakeoverEmitter
import io.github.luka380.peermarket.shared.proto.FailureFrameType
import io.github.luka380.peermarket.shared.id.NodeId
import io.github.luka380.peermarket.shared.id.UuidV7
import io.github.luka380.peermarket.shared.proto.Envelope
import io.github.luka380.peermarket.shared.proto.FrameType
import io.github.luka380.peermarket.shared.proto.HelloBody
import io.github.luka380.peermarket.shared.proto.KnownPeer
import io.github.luka380.peermarket.shared.proto.PongBody
import io.github.luka380.peermarket.shared.proto.WelcomeBody
import io.github.luka380.peermarket.shared.time.LamportClock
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

    val settings = io.github.luka380.peermarket.node.settings.SettingsRegistry(cfg)

    val clock = LamportClock()
    val shaper = LatencyShaper(
        baseRange = { settings.baseRange() },
        jitter    = { settings.jitterMs() },
        enabled   = { settings.simulateEnabled() },
    )
    val selfPeerHost = bestSelfHost()
    val selfControlHost = cfg.advertiseControlHost ?: selfPeerHost
    val selfControlPort = cfg.advertiseControlPort ?: cfg.controlPort
    val self = FingerTable.Peer(
        nodeId = selfId,
        host = selfPeerHost,
        port = cfg.listenPort,
        ringKey = selfRingKey,
        controlHost = selfControlHost,
        controlPort = selfControlPort,
    )
    val finger = FingerTable(self)
    val maxNeighborsAuto =
        cfg.maxNeighbors ?: defaultMaxNeighbors(estimatedSize = 8, replicas = cfg.shardReplicas)
    val neighbors = NeighborManager(
        selfId = selfId,
        table = finger,
        maxNeighbors = { settings.maxNeighbors() ?: maxNeighborsAuto },
    )
    // Latency blacklist: peerKey ("host:port") → wall-clock ms when the cooldown ends.
    // Populated by the eviction loop below; consulted by NeighborManager.acceptPeer
    // so gossip can't immediately re-add a peer we just evicted for being too slow.
    val latencyBlacklist = java.util.concurrent.ConcurrentHashMap<String, Long>()
    neighbors.acceptPeer = { peer ->
        val expiry = latencyBlacklist["${peer.host}:${peer.port}"] ?: 0L
        System.currentTimeMillis() >= expiry
    }

    val scope = CoroutineScope(Dispatchers.Default + SupervisorJob())
    val commandQueue = io.github.luka380.peermarket.node.market.CommandQueue(scope)
    val settingsController = io.github.luka380.peermarket.node.settings.SettingsController(settings)
    val peerClient = PeerClient()
    // Idempotency: same (msgId, from) seen via a different path → drop body.
    // recordSeen for failure detection still fires (the sender did transmit).
    val seenMessages = io.github.luka380.peermarket.node.transport.SeenMessages(capacity = 8_192)
    val links = LinkManager(peerClient, shaper, onInbound = { env ->
        val key = io.github.luka380.peermarket.node.transport.SeenMessages.key(env.msgId, env.from)
        if (!seenMessages.seenOrRecord(key)) {
            handleInbound(env, clock, neighbors)
        }
    })

    // ---- Shard layer ----
    val membershipStore = ShardMembershipStore(
        InitialAssignment.compute(nodes = listOf(selfId), replicas = cfg.shardReplicas)
    )
    val itemStore = ItemStore()

    // Forward declaration: the outbound adapter dispatches inbound envelopes for
    // self-addressed sends (toNodeId == selfId). The handler stack (commandService,
    // shardManager) is constructed below, so we capture them through an array slot.
    val selfDispatchRef = arrayOfNulls<suspend (Envelope) -> Unit>(1)

    val directory = io.github.luka380.peermarket.node.topology.Directory()
    directoryRef[0] = directory
    // Self is always in the directory.
    directory.record(self)
    val outboundAdapter = object : Replication.Outbound {
        override suspend fun send(toNodeId: NodeId, envelope: Envelope) {
            if (toNodeId == selfId) {
                selfDispatchRef[0]?.invoke(envelope)
                return
            }
            // Resolution order:
            //   1) exact NodeId match in the finger table
            //   2) synthetic "host:port" id — match on address among neighbors
            //   3) Directory (gossiped global nodeId → host:port map) — dial on demand
            //   4) last resort: parse a "host:port" toNodeId and dial directly
            val peers = finger.neighbors()
            val byId = peers.firstOrNull { it.nodeId == toNodeId }
            if (byId != null) {
                links.send(PeerAddress(byId.nodeId.value, byId.host, byId.port), envelope)
                return
            }
            val v = toNodeId.value
            val idx = v.lastIndexOf(':')
            if (idx > 0) {
                val host = v.substring(0, idx)
                val port = v.substring(idx + 1).toIntOrNull()
                if (port != null) {
                    val byAddr = peers.firstOrNull { it.host == host && it.port == port }
                    if (byAddr != null) {
                        links.send(PeerAddress(byAddr.nodeId.value, byAddr.host, byAddr.port), envelope)
                    } else {
                        links.send(PeerAddress(toNodeId.value, host, port), envelope)
                    }
                    return
                }
            }
            val dirPeer = directory.lookup(toNodeId)
            if (dirPeer != null) {
                links.send(PeerAddress(dirPeer.nodeId.value, dirPeer.host, dirPeer.port), envelope)
                return
            }
            // Truly unknown — drop quietly.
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
        directory = directory,
    )

    // ---- Failure detection ----
    val failureTracker = FailureTracker()
    val takeoverEmitter = TakeoverEmitter(selfId, itemStore)
    val witnessResponder = WitnessResponder(
        selfId = selfId,
        tracker = failureTracker,
        outbound = outboundAdapter,
        weakFailMs = { settings.weakFailMs() },
    )
    val failureDetector = FailureDetector(
        selfId = selfId,
        tracker = failureTracker,
        outbound = outboundAdapter,
        peers = { finger.neighbors().map { it.nodeId } },
        weakFailMs = { settings.weakFailMs() },
        strongFailMs = { settings.strongFailMs() },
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

            // Gossip the updated membership + directory.
            val gossipBody = Gossip.encodeFull(membershipStore, selfId, directory)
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
        // (1) Failure detection first — even a duplicate proves the sender is alive.
        failureDetector.recordSeen(NodeId(env.from))
        clock.observe(env.lamport)
        // (2) Idempotency — same (msgId, from) seen via another route → skip body.
        val dedupeKey = io.github.luka380.peermarket.node.transport.SeenMessages.key(env.msgId, env.from)
        if (seenMessages.seenOrRecord(dedupeKey)) return@PeerServer
        when (env.type) {
            FrameType.HELLO -> {
                val body = Json.decodeFromJsonElement(HelloBody.serializer(), env.body)
                val incoming = FingerTable.Peer(
                    nodeId = NodeId(body.nodeId),
                    host = body.listenHost,
                    port = body.listenPort,
                    ringKey = body.ringKey,
                    controlHost = body.controlHost.ifBlank { body.listenHost },
                    controlPort = body.controlPort,
                )
                neighbors.observe(incoming)
                directory.record(incoming)
                clock.observe(env.lamport)
                failureDetector.recordSeen(NodeId(env.from))
                val w = WelcomeBody(
                    nodeId = selfId.value,
                    listenHost = self.host,
                    listenPort = cfg.listenPort,
                    ringKey = selfRingKey,
                    controlPort = self.controlPort,
                    controlHost = self.controlHost,
                    knownPeers = finger.neighbors().map {
                        KnownPeer(
                            it.nodeId.value, it.host, it.port, it.ringKey,
                            it.controlPort, it.controlHost,
                        )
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

    // mDNS is lazy: JmDNS is created on first discover()/advertise() and only when
    // the provider is enabled. With the default bootstrap-only config, mDNS never
    // touches multicast — no JmDNS thread, no log noise — making each node fully
    // self-contained at boot regardless of the network environment.
    val mdns = MdnsDiscovery(
        enabled = { "mdns" in settings.providers() && settings.mdnsEnabled() },
        timeoutMs = { cfg.mdns.timeoutMs },
    )

    val discovery = io.github.luka380.peermarket.node.discovery.DiscoveryService(
        listOf(
            io.github.luka380.peermarket.node.discovery.StaticDiscovery(
                enabled = { "static" in settings.providers() },
                peers = { settings.staticPeers() },
            ),
            io.github.luka380.peermarket.node.discovery.BootstrapDiscovery(
                enabled = { "bootstrap" in settings.providers() },
                client = BootstrapClient(cfg.bootstrap.host, cfg.bootstrap.port),
            ),
            mdns,
        )
    )
    val selfContact = io.github.luka380.peermarket.node.discovery.SelfContact(
        nodeId = selfId.value, peerHost = self.host, listenPort = cfg.listenPort,
        controlHost = self.controlHost, controlPort = self.controlPort,
    )
    discovery.advertise(selfContact)

    // ---- Market commands ----
    val commandService = CommandService(
        selfId = selfId,
        selfHost = self.host,  // peer-routable host — for SUB_REGISTER etc.
        selfPort = cfg.listenPort,
        membership = membershipStore,
        store = itemStore,
        outbound = outboundAdapter,
        clock = clock,
        neighborsOf = { finger.neighbors().map { it.nodeId } },
        onStop = {
            MarketLogger.boot("stop received, shutting down")
            runCatching { links.closeAll() }
            runCatching { peerClient.close() }
            runCatching { server.stop() }
            runCatching { discovery.close() }
            kotlin.system.exitProcess(0)
            error("unreachable")
        },
    )
    commandServiceRef[0] = commandService

    // Self-dispatch for outbound.send(selfId, _): route envelopes addressed to self
    // through the same handler stack as inbound peer messages. Without this,
    // single-node bootstrap and self-as-primary writes would deadlock.
    selfDispatchRef[0] = { env ->
        val from = NodeId(env.from)
        when {
            commandService.handleInbound(env, from) -> {}
            shardManager.handle(env, replyTo = from) -> {}
            else -> handleInbound(env, clock, neighbors)
        }
    }

    // ---- Control channel for the GUI ----
    io.github.luka380.peermarket.node.control.ControlSink.install()

    // ---- File-based command I/O (default) ----
    // Resolve ./files/<test>-input + <test>-output (or input.txt/output.txt) and tee
    // every emitted tag into the output file. Installed AFTER ControlSink so the GUI
    // stream + stdout still receive every line. Returns the input file to replay.
    val ioSpec = io.github.luka380.peermarket.node.io.TestIo.resolve(args)
    val inputFile = io.github.luka380.peermarket.node.io.TestIo.install(ioSpec)
    MarketLogger.boot(
        "io folder=${ioSpec.folder ?: "files"} test=${ioSpec.test ?: "(default)"} " +
            "input=${ioSpec.input} output=${ioSpec.output}"
    )
    val controlServer = io.github.luka380.peermarket.node.control.ControlServer(
        listenPort = cfg.controlPort,
        advertisedControlPort = self.controlPort,
        advertisedControlHost = self.controlHost,
        service = commandService,
        finger = finger,
        store = itemStore,
        shaper = shaper,
        queue = commandQueue,
        settings = settings,
        onKill = {
            MarketLogger.boot("control: KILL — exiting")
            runCatching { links.closeAll() }
            runCatching { peerClient.close() }
            runCatching { server.stop() }
            runCatching { discovery.close() }
            kotlin.system.exitProcess(0)
            error("unreachable")
        },
    )
    controlServer.start()

    suspend fun helloSeed(seed: io.github.luka380.peermarket.node.discovery.BootstrapContact) {
        val peer = PeerAddress(seed.nodeId, seed.host, seed.port)
        runCatching { links.connect(peer) }.onFailure { return }
        val hello = HelloBody(
            nodeId = selfId.value,
            listenHost = self.host,
            listenPort = cfg.listenPort,
            ringKey = selfRingKey,
            controlPort = self.controlPort,
            controlHost = self.controlHost,
        )
        runCatching {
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
        }
    }

    suspend fun sendHello(peer: PeerAddress) {
        val hello = HelloBody(
            nodeId = selfId.value,
            listenHost = self.host,
            listenPort = cfg.listenPort,
            ringKey = selfRingKey,
            controlPort = self.controlPort,
            controlHost = self.controlHost,
        )
        runCatching {
            links.send(
                peer,
                Envelope(
                    type = FrameType.HELLO,
                    msgId = UuidV7.newString(),
                    from = selfId.value, to = peer.nodeId,
                    lamport = clock.tick(), epoch = 0, ttl = 1,
                    body = Json.encodeToJsonElement(HelloBody.serializer(), hello),
                ),
            )
        }
    }

    val seeds = discovery.discover(selfId.value)
    if (seeds.isEmpty()) MarketLogger.neighbors(selfId, emptyList())
    else seeds.forEach { helloSeed(it) }

    // Background re-discovery: as long as we have fewer than maxNeighbors,
    // retry the bootstrap/mDNS/static for replacement seeds. This re-fires after a
    // latency eviction drops us below the cap so we don't stay degraded.
    scope.launch {
        while (true) {
            kotlinx.coroutines.delay(2_500)
            if (finger.neighbors().size >= (settings.maxNeighbors() ?: maxNeighborsAuto)) continue
            val found = discovery.discover(selfId.value)
            for (retry in found) {
                if (finger.neighbors().any { it.nodeId.value == retry.nodeId }) continue
                // Don't re-attach to a peer that's currently blacklisted for latency.
                val key = "${retry.host}:${retry.port}"
                val expiry = latencyBlacklist[key] ?: 0L
                if (System.currentTimeMillis() < expiry) continue
                helloSeed(retry)
            }
        }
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

    // Latency-aware eviction: if a peer's simulated latency exceeds the
    // configured hard threshold, drop it from the finger table, close the
    // session, and put it in the blacklist for a cooldown so gossip doesn't
    // re-add it. The re-discovery loop above will then look for a fresh seed.
    scope.launch {
        val cooldownMs = 30_000L
        while (true) {
            kotlinx.coroutines.delay(2_000)
            val hardMs = settings.linkHardMs()
            for (peer in finger.neighbors()) {
                val peerKey = "${peer.host}:${peer.port}"
                val cur = shaper.baseLatencyMs(peerKey)
                if (cur > hardMs) {
                    MarketLogger.latencyEvict(peer.nodeId, cur, hardMs)
                    neighbors.forget(peer.nodeId)
                    runCatching { links.close(PeerAddress(peer.nodeId.value, peer.host, peer.port)) }
                    latencyBlacklist[peerKey] = System.currentTimeMillis() + cooldownMs
                    // Also forget the FailureTracker entry so it can't cause
                    // a phantom weak-fail right after the eviction.
                    failureTracker.forget(peer.nodeId)
                }
            }
            // Garbage-collect expired blacklist entries so the same peer can
            // come back later if its latency drops.
            val now = System.currentTimeMillis()
            latencyBlacklist.entries.removeIf { it.value < now }
        }
    }

    // Periodic membership convergence: when the known peer set changes, every node
    // deterministically recomputes InitialAssignment over the same sorted node set
    // with a strictly larger epoch, then gossips. Also dials any neighbor we don't
    // yet have a session to so search/replication traffic can flow.
    scope.launch {
        var lastKnown: Set<NodeId> = emptySet()
        while (true) {
            kotlinx.coroutines.delay(1_500)
            val peers = finger.neighbors()
            val known = (peers.map { it.nodeId } + selfId).toSet()
            if (known != lastKnown) {
                val sortedKnown = known.toList().sortedBy { it.value }
                val recomputed = InitialAssignment.compute(sortedKnown, cfg.shardReplicas)
                val cur = membershipStore.snapshot()
                val bumped = recomputed.copy(
                    epoch = cur.epoch + 1,
                    lamport = clock.tick(),
                )
                membershipStore.merge(bumped)
                lastKnown = known
            }
            for (p in peers) {
                val addr = PeerAddress(p.nodeId.value, p.host, p.port)
                val wasConnected = "${p.host}:${p.port}" in links.connectedKeys()
                if (!wasConnected) {
                    runCatching { links.connect(addr) }
                    // Greet so the peer's NeighborManager learns our host + control port.
                    sendHello(addr)
                }
            }
            val snap = membershipStore.snapshot()
            val body = Gossip.encodeFull(membershipStore, selfId, directory)
            for (p in peers) {
                runCatching {
                    outboundAdapter.send(
                        p.nodeId,
                        Gossip.envelopeFor(
                            selfId = selfId, toNodeId = p.nodeId,
                            body = body, lamport = clock.tick(), epoch = snap.epoch,
                        ),
                    )
                }
            }
        }
    }

    // Periodic item anti-entropy: re-push every locally-held item to the CURRENT
    // replica set of its shard. Closes the re-replication gap — items listed before
    // the topology converged (or whose shard was later reassigned) get backfilled to
    // their new replicas, so `buy` resolves stock correctly instead of OUT_OF_STOCK.
    // Idempotent (LWW upsert on receipt); the owner + current replicas do the work.
    scope.launch {
        while (true) {
            kotlinx.coroutines.delay(2_000)
            runCatching { replication.antiEntropyPush() }
        }
    }

    // ---- CLI loop ----
    // Before replaying a scripted input file, wait until this node has joined the
    // network (>=1 neighbor) — bounded by a timeout for the lone first node — then a
    // short grace so membership gossip + one item anti-entropy cycle land. This makes
    // file-scripted `buy`/`search` resolve against a converged view with stock
    // backfilled, instead of racing the join. Live stdin/GUI commands are unaffected.
    val awaitReady: suspend () -> Unit = {
        val joinDeadline = System.currentTimeMillis() + 6_000
        while (finger.neighbors().isEmpty() && System.currentTimeMillis() < joinDeadline) {
            kotlinx.coroutines.delay(200)
        }
        kotlinx.coroutines.delay(3_000)  // gossip convergence + first anti-entropy push
    }
    CliLoop(commandService, settingsController, commandQueue, scope, inputFile, awaitReady).start()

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
        val welcomer = FingerTable.Peer(
            nodeId = NodeId(w.nodeId),
            host = w.listenHost,
            port = w.listenPort,
            ringKey = w.ringKey,
            controlHost = w.controlHost.ifBlank { w.listenHost },
            controlPort = w.controlPort,
        )
        neighbors.observe(welcomer)
        directoryRef[0]?.record(welcomer)
        w.knownPeers.forEach { kp ->
            val peer = FingerTable.Peer(
                nodeId = NodeId(kp.nodeId), host = kp.host, port = kp.port,
                ringKey = kp.ringKey,
                controlHost = kp.controlHost.ifBlank { kp.host },
                controlPort = kp.controlPort,
            )
            neighbors.observe(peer)
            directoryRef[0]?.record(peer)
        }
    }
}

// Holder so the file-local handleInbound can reach the per-node Directory.
private val directoryRef = arrayOfNulls<io.github.luka380.peermarket.node.topology.Directory>(1)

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
