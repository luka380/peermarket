package io.github.luka380.peermarket.node

import io.github.luka380.peermarket.node.config.Settings
import io.github.luka380.peermarket.node.failure.FailureDetector
import io.github.luka380.peermarket.node.failure.Witness
import io.github.luka380.peermarket.node.log.EventLog
import io.github.luka380.peermarket.node.market.Market
import io.github.luka380.peermarket.node.market.Publisher
import io.github.luka380.peermarket.node.market.SearchEngine
import io.github.luka380.peermarket.node.market.Subscriptions
import io.github.luka380.peermarket.node.market.Takeover
import io.github.luka380.peermarket.node.mutex.FairMutex
import io.github.luka380.peermarket.node.shard.GroupKeeper
import io.github.luka380.peermarket.node.shard.ListingRegister
import io.github.luka380.peermarket.node.shard.ReplicaStore
import io.github.luka380.peermarket.node.shard.ShardDirectory
import io.github.luka380.peermarket.node.topology.Overlay
import io.github.luka380.peermarket.node.topology.RingMaintenance
import io.github.luka380.peermarket.node.topology.RoutingTable
import io.github.luka380.peermarket.node.transport.Connection
import io.github.luka380.peermarket.node.transport.Handshake
import io.github.luka380.peermarket.node.transport.LatencyShaper
import io.github.luka380.peermarket.node.transport.Links
import io.github.luka380.peermarket.node.transport.Network
import io.github.luka380.peermarket.shared.ItemId
import io.github.luka380.peermarket.shared.LamportClock
import io.github.luka380.peermarket.shared.NodeId
import io.github.luka380.peermarket.shared.Peer
import io.github.luka380.peermarket.shared.protocol.Accept
import io.github.luka380.peermarket.shared.protocol.Bye
import io.github.luka380.peermarket.shared.protocol.CanHold
import io.github.luka380.peermarket.shared.protocol.Exchange
import io.github.luka380.peermarket.shared.protocol.Find
import io.github.luka380.peermarket.shared.protocol.Found
import io.github.luka380.peermarket.shared.protocol.GroupAccept
import io.github.luka380.peermarket.shared.protocol.GroupPrepare
import io.github.luka380.peermarket.shared.protocol.Groups
import io.github.luka380.peermarket.shared.protocol.HandOver
import io.github.luka380.peermarket.shared.protocol.HandedOver
import io.github.luka380.peermarket.shared.protocol.HeldListing
import io.github.luka380.peermarket.shared.protocol.Install
import io.github.luka380.peermarket.shared.protocol.LockAnnounce
import io.github.luka380.peermarket.shared.protocol.LockLeave
import io.github.luka380.peermarket.shared.protocol.LockReply
import io.github.luka380.peermarket.shared.protocol.LockRequest
import io.github.luka380.peermarket.shared.protocol.Message
import io.github.luka380.peermarket.shared.protocol.NeighbourStatus
import io.github.luka380.peermarket.shared.protocol.NodeStatus
import io.github.luka380.peermarket.shared.protocol.Notify
import io.github.luka380.peermarket.shared.protocol.Ping
import io.github.luka380.peermarket.shared.protocol.Pong
import io.github.luka380.peermarket.shared.protocol.Prepare
import io.github.luka380.peermarket.shared.protocol.RenewContact
import io.github.luka380.peermarket.shared.protocol.Repair
import io.github.luka380.peermarket.shared.protocol.Seal
import io.github.luka380.peermarket.shared.protocol.Search
import io.github.luka380.peermarket.shared.protocol.StateRequest
import io.github.luka380.peermarket.shared.protocol.Subscribe
import io.github.luka380.peermarket.shared.protocol.SubscribeReply
import io.github.luka380.peermarket.shared.protocol.Sync
import io.github.luka380.peermarket.shared.protocol.WitnessReply
import io.github.luka380.peermarket.shared.protocol.WitnessRequest
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * One member of the marketplace. All its state is only touched from the scope of its [runtime]. It knows nothing about
 * sockets, files or threads, so a test can run many nodes in one process.
 */
class MarketNode(
    val self: Peer,
    val settings: Settings,
    private val runtime: NodeRuntime,
    network: Network,
    replicas: Int,
    clusterKey: String? = null,
    val log: EventLog = EventLog(),
) {
    /** Names the network this node belongs to, null until it has joined. Nodes of different networks never mix. */
    var networkId: String? = null
        private set
    val joined: Boolean get() = entered.isCompleted
    private val entered = CompletableDeferred<Unit>()
    private var stopping = false

    /**
     * Tells the bootstrap server about a living member, if this node uses one. The network does this about once a minute,
     * no matter how many nodes it has. So a server that was cut off or has lost its memory still finds it.
     */
    var onRenewContact: (suspend (Peer) -> Unit)? = null
    private var renewedAt: Long? = null

    private val clock = LamportClock()
    private val shaper = LatencyShaper(settings, runtime.random)
    private val links: Links =
        Links(
            self,
            runtime,
            network,
            Handshake(self, clusterKey) { networkId },
            shaper,
            log,
            onMessage = { link, envelope -> overlay.receive(link, envelope) },
        )
    private val detector: FailureDetector =
        FailureDetector(
            runtime,
            settings,
            log,
            watched = { watched() },
            ping = { overlay.tell(it.id, Ping(runtime.now())) },
            askWitness = ::askWitness,
            onDead = { ring.lose(it) },
        )
    private val table = RoutingTable(self, { links.all }, settings, detector::isSuspected)
    private val overlay: Overlay = Overlay(self, runtime, clock, links, table, detector::heard, ::handle)
    private val directory = ShardDirectory()
    private val ring = RingMaintenance(self, runtime, links, table, overlay, directory, log)
    private val witness =
        Witness(
            { detector },
            trusted = { links.all.map { it.peer.id } },
            ask = { id, request -> overlay.ask(id, request) as? WitnessReply },
            probe = { links.probe(it.host, it.port)?.id == it.id },
        )
    private val store = ReplicaStore(self, runtime, settings, directory) { to, message -> overlay.tell(to, message) }
    private val register = ListingRegister(self.id, runtime, overlay, directory)
    private val keeper =
        GroupKeeper(self, runtime, overlay, store, directory, register, replicas, detector::isDead) { group ->
            links.all.forEach { overlay.tell(it.peer.id, Groups(listOf(group))) }
        }
    private val mutex = FairMutex(self.id, runtime, settings, overlay, directory)
    private val publisher = Publisher(runtime) { to, notice -> overlay.tell(to, notice) }

    val market =
        Market(self, runtime, clock, register, directory, mutex, log, {
            links.all.isEmpty()
        }, onListed = publisher::publish)
    private val takeover = Takeover(self, store, keeper, { detector }, market, log)
    val search = SearchEngine(runtime, overlay, directory, log)
    val subscriptions =
        Subscriptions(
            self,
            probe = { links.probe(it.host, it.port) },
            ask = { id, request -> overlay.ask(id, request) as? SubscribeReply },
            log,
        )

    /** Starts a new, empty market with this node as its only member. */
    fun found(networkId: String) {
        this.networkId = networkId
        store.found()
        begin()
    }

    /** Joins the network of the node at the given address. Returns false if that is not possible. */
    suspend fun join(host: String, port: Int): Boolean {
        val contact = links.open(host, port) ?: return false
        networkId = contact.network
        if (contact.network == null || !ring.join()) {
            links.closeAll()
            networkId = null
            return false
        }
        begin()
        return true
    }

    private fun begin() {
        entered.complete(Unit)
        ring.printNeighbours()
        runtime.repeat({ RingMaintenance.ROUND_MS }) { ring.round() }
        runtime.repeat({ FailureDetector.CHECK_MS }) {
            detector.check()
            links.closeOneSided(settings.weakFailMs) { detector.heardWithin(it, settings.weakFailMs) }
        }
        runtime.repeat({ GroupKeeper.ROUND_MS }) { keeper.round() }
        runtime.repeat({ GroupKeeper.ROUND_MS }) { keeper.compareCopies() }
        runtime.repeat({ Takeover.ROUND_MS }) { takeover.round() }
        runtime.repeat({ Subscriptions.ROUND_MS }) { subscriptions.round() }
        runtime.repeat({ RENEW_MS }) { if (table.isResponsibleFor(0UL)) renewContact() }
    }

    suspend fun awaitJoined() = entered.await()

    /** Names a member to the bootstrap server, or passes this on along the ring if this node does not use one. */
    private suspend fun renewContact() {
        // While nodes disagree about the ring, this may arrive from two sides or go round in circles.
        if (renewedAt?.let { runtime.now() - it < RENEW_MS / 2 } == true) return
        renewedAt = runtime.now()
        val name = onRenewContact
        if (name == null || stopping) {
            val next = ring.successors.firstOrNull { !detector.isSuspected(it.id) } ?: table.successor
            next?.let { overlay.tell(it.id, RenewContact) }
        } else {
            val healthy = links.all.map { it.peer }.filterNot { detector.isSuspected(it.id) }
            name((healthy + self).random(runtime.random))
        }
    }

    /** Serves a connection from another node until it ends. May be called from any thread. */
    suspend fun accept(connection: Connection) = runtime.launch { links.accept(connection) }.join()

    /** Gives shards and listings to other nodes and says goodbye, so nothing is lost and nobody has to notice. */
    suspend fun leave() {
        if (!joined || stopping) return
        stopping = true
        if (links.all.isEmpty()) return
        if (!keeper.handOver(HAND_OVER_LIMIT_MS)) log.node("leaving without having handed over everything")
        val left = handOverListings()
        if (left > 0) log.node("leaving $left listings behind, which the others take over once they notice")
        links.all.map { it.peer.id }.forEach { overlay.tell(it, Bye) }
        delay(FAREWELL_MS + settings.latencyMaxMs)
        links.closeAll()
    }

    /** Asks other nodes to continue to sell for this one. Returns how many listings are still without a new owner. */
    private suspend fun handOverListings(): Int {
        val deadline = runtime.now() + HAND_OVER_LISTINGS_LIMIT_MS
        while (market.owned.isNotEmpty() && runtime.now() < deadline) {
            val before = market.owned.size
            val byHeir =
                market.owned.groupBy { item ->
                    val holders = directory[item]?.members.orEmpty().map { it.id }.filter { it != self.id }
                    holders.firstOrNull { !detector.isSuspected(it) } ?: holders.firstOrNull()
                }
            coroutineScope {
                for ((heir, items) in byHeir) {
                    if (heir != null) launch { handOver(heir, items, deadline) }
                }
            }
            if (market.owned.size == before) delay(HAND_OVER_PAUSE_MS)
        }
        return market.owned.size
    }

    private suspend fun handOver(heir: NodeId, items: List<ItemId>, deadline: Long) {
        for (part in items.chunked(HAND_OVER_AT_ONCE)) {
            val limit = minOf(HAND_OVER_LIMIT_MS, deadline - runtime.now())
            val reply = (if (limit > 0) overlay.ask(heir, HandOver(self, part), limit) else null) as? HandedOver
            market.owned -= reply?.items.orEmpty().toSet()
            if (reply == null) return
        }
    }

    private suspend fun handle(from: NodeId, message: Message): Message? {
        when (message) {
            is Ping -> return Pong(message.sentAt)
            is Pong -> links[from]?.roundTripMs = runtime.now() - message.sentAt
            is Exchange -> return ring.onExchange(from, message)
            is Find -> return ring.onFind(message)
            is WitnessRequest -> return witness.testify(message)
            is Bye -> ring.forget(from)
            // It ends at the start of the ring, if nobody uses a bootstrap server.
            is RenewContact -> if (!table.isResponsibleFor(0UL)) renewContact()
            is CanHold -> return keeper.answer()
            is Groups -> message.groups.forEach(directory::learn)
            is Prepare -> return store.answer(message)
            is Accept -> return store.answer(message)
            is GroupPrepare -> return store.answer(message)
            is GroupAccept -> return store.answer(message)
            is Seal -> return store.answer(message)
            is Install -> return store.answer(message)
            is StateRequest -> return store.answer(message)
            is Sync -> return store.answer(message)
            is Repair -> store.answer(from, message).forEach { register.rewrite(it) }
            is LockAnnounce -> return store.answer(message)
            is LockLeave -> return store.answer(message)
            is LockRequest -> return mutex.answer(from, message)
            is LockReply -> mutex.onReply(from, message)
            is Search -> return store.answer(message)
            is Subscribe -> return publisher.answer(from, message)
            is Notify -> if (subscriptions.onNotify(from, message)) subscriptions.round()

            is HandOver -> {
                return HandedOver(
                    if (stopping || message.owner.id != from) {
                        emptyList()
                    } else {
                        takeover.accept(message.owner, message.items)
                    },
                )
            }

            // Answers reach whoever asked and do not arrive here.
            else -> Unit
        }
        return null
    }

    private fun watched(): Collection<Peer> =
        (links.all.map { it.peer } + store.all.flatMap { it.group.members } + takeover.watchedOwners())
            .filter { it.id != self.id }
            .distinctBy { it.id }

    private suspend fun askWitness(suspect: Peer): Boolean? {
        val alive = witness.consult(suspect)
        // Others can reach it, so only the link may be broken. The next round opens a new one.
        if (alive == true) links.close(suspect.id)
        return alive
    }

    /** The nodes at a position of the ring, starting with the responsible one, and the number of hops to it. */
    suspend fun locate(key: ULong): Found? = overlay.find(key)

    fun status() =
        NodeStatus(
            self = self,
            joined = joined,
            neighbours =
                links.all.sortedBy { it.peer.id }.map {
                    NeighbourStatus(
                        it.peer,
                        detector.isSuspected(it.peer.id),
                        it.roundTripMs,
                        shaper.baseDelay(it.peer.id),
                    )
                },
            suspects = watched().filter { detector.isSuspected(it.id) && !detector.isDead(it.id) }.sortedBy { it.id },
            successor = table.successor?.id,
            predecessor = table.predecessor?.id,
            shards = store.all.size,
            listingCount = store.all.sumOf { it.listings.size },
            listings =
                store.all.flatMap { it.listings }.map { it.listing }.sortedBy { it.id }.take(MAX_SHOWN).map {
                    HeldListing(it.id.value, it.name, it.remaining, it.owner.id)
                },
            settings = settings.all(),
        )

    fun printStatus() {
        val status = status()
        log.node(
            "id:${self.id} address:${self.host}:${self.port} shards:${status.shards} listings:${status.listingCount}",
        )
        for (neighbour in status.neighbours) {
            log.node(
                "neighbour:${neighbour.peer.id} address:${neighbour.peer.host}:${neighbour.peer.port} " +
                    "round_trip_ms:${neighbour.roundTripMs ?: "?"} suspected:${neighbour.suspected}",
            )
        }
        for (listing in status.listings) {
            log.node(
                "copy_of:${listing.item} name:\"${listing.name}\" qty:${listing.remaining} owner_id:${listing.owner}",
            )
        }
    }

    fun setSimulatedDelay(neighbour: NodeId, milliseconds: Int) {
        require(links[neighbour] != null) { "$neighbour is not a neighbour" }
        shaper.choose(neighbour, milliseconds)
    }

    private companion object {
        const val MAX_SHOWN = 200
        const val RENEW_MS = 60_000L
        const val HAND_OVER_LIMIT_MS = 20_000L
        const val HAND_OVER_AT_ONCE = 50
        const val HAND_OVER_LISTINGS_LIMIT_MS = 60_000L
        const val HAND_OVER_PAUSE_MS = 500L
        const val FAREWELL_MS = 200L
    }
}
