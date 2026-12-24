package io.github.luka380.peermarket.node.topology

import io.github.luka380.peermarket.node.NodeRuntime
import io.github.luka380.peermarket.node.log.EventLog
import io.github.luka380.peermarket.node.shard.ShardDirectory
import io.github.luka380.peermarket.node.transport.Link
import io.github.luka380.peermarket.node.transport.Links
import io.github.luka380.peermarket.shared.NodeId
import io.github.luka380.peermarket.shared.Peer
import io.github.luka380.peermarket.shared.Ring
import io.github.luka380.peermarket.shared.protocol.Exchange
import io.github.luka380.peermarket.shared.protocol.ExchangeReply
import io.github.luka380.peermarket.shared.protocol.Find
import io.github.luka380.peermarket.shared.protocol.Found
import io.github.luka380.peermarket.shared.protocol.Groups
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Keeps the ring in order without anybody in charge. In every round a node tells its neighbours which nodes it knows,
 * learns theirs, and then moves its links to the ones that suit its place best. This handles newcomers, failures and
 * the reunion of a network that was split in the same way.
 */
class RingMaintenance(
    private val self: Peer,
    private val runtime: NodeRuntime,
    private val links: Links,
    private val table: RoutingTable,
    private val overlay: Overlay,
    private val directory: ShardDirectory,
    private val log: EventLog,
) {
    /** Nodes heard of from others. Whether they exist shows when a link to them is opened. */
    private val candidates = HashMap<NodeId, Pair<Peer, Long>>()

    /** Nodes that could not be reached, and when to try again. */
    private val unreachable = HashMap<NodeId, Long>()

    /** Nodes that were given up. The network may only have been split, so now and then one of them is tried again. */
    private val lost = LinkedHashMap<NodeId, Pair<Peer, Long>>()
    private val unwantedSince = HashMap<NodeId, Long>()
    private var printed: Set<NodeId>? = null
    private var round = 0

    /** The nodes that follow this one on the ring, nearest first. Those after the first come from hearsay. */
    var successors: List<Peer> = emptyList()
        private set

    /** Finds the place of this node on the ring, starting with a link to any member. */
    suspend fun join(): Boolean {
        val deadline = runtime.now() + JOIN_LIMIT_MS
        while (runtime.now() < deadline) {
            val replies = exchangeWith(links.all.toList())
            openWanted()
            val successor = table.successor ?: return false
            val before = replies[successor.id]?.predecessor
            val between = before != null && before.id != self.id && Ring.inArc(before.key, self.key, successor.key)
            if (before != null && !between && missing().isEmpty()) return true
            delay(JOIN_PAUSE_MS)
        }
        return false
    }

    suspend fun round() {
        round++
        openWanted()
        val others = links.all.filter { it.peer.id != table.successor?.id && it.peer.id != table.predecessor?.id }
        exchangeWith(
            listOfNotNull(table.successor, table.predecessor).distinct().mapNotNull { links[it.id] } +
                listOfNotNull(others.randomOrNull(runtime.random)),
        )
        findFinger()
        if (round % LOST_EVERY == 0) tryLost()
        closeUnwanted()
        printNeighbours()
    }

    fun onExchange(from: NodeId, message: Exchange): ExchangeReply {
        learn(message.known)
        return ExchangeReply(
            known = table.around(Ring.keyOf(from.value), verified(), AROUND),
            successors = successors,
            predecessor = table.predecessor,
            groups = directory.newerThan(message.epochs),
            epochs = directory.epochs(),
        )
    }

    fun onFind(message: Find): Found = Found(listOf(self) + successors, hops = 0)

    /** The node was given up by the failure detector. */
    fun lose(peer: Peer) {
        forget(peer.id)
        unreachable[peer.id] = runtime.now() + UNREACHABLE_MS
        lost[peer.id] = peer to runtime.now() + REMEMBER_LOST_MS
        if (lost.size > MAX_LOST) lost.remove(lost.keys.first())
    }

    /** The node has left for good. */
    fun forget(id: NodeId) {
        links.close(id)
        candidates -= id
        successors = successors.filter { it.id != id }
    }

    private suspend fun exchangeWith(targets: List<Link>): Map<NodeId, ExchangeReply> {
        val replies = HashMap<NodeId, ExchangeReply>()
        coroutineScope {
            for (link in targets) {
                launch {
                    val question = Exchange(table.around(link.peer.key, verified(), AROUND), directory.epochs())
                    val reply =
                        overlay.ask(link.peer.id, question, EXCHANGE_LIMIT_MS) as? ExchangeReply ?: return@launch
                    replies[link.peer.id] = reply
                    learn(reply.known + reply.successors)
                    reply.groups.forEach(directory::learn)
                    val news = directory.newerThan(reply.epochs)
                    if (news.isNotEmpty()) overlay.tell(link.peer.id, Groups(news))
                }
            }
        }
        val successor = table.successor
        successors =
            if (successor == null) {
                emptyList()
            } else {
                val further = replies[successor.id]?.successors ?: successors.filter { it.id != successor.id }
                (listOf(successor) + further).takeWhile { it.id != self.id }.distinctBy { it.id }.take(MAX_SUCCESSORS)
            }
        return replies
    }

    private fun learn(peers: Collection<Peer>) {
        val now = runtime.now()
        for (peer in peers) {
            if (peer.id != self.id && links[peer.id] == null) candidates[peer.id] = peer to now
        }
        if (candidates.size > MAX_CANDIDATES) {
            candidates.entries.sortedBy { it.value.second }.take(candidates.size - MAX_CANDIDATES)
                .forEach { candidates -= it.key }
        }
    }

    /** Only nodes this one has a link to are passed on. Otherwise dead nodes would live on as rumours. */
    private fun verified(): List<Peer> = links.all.map { it.peer }

    private fun wanted(): Set<Peer> {
        val now = runtime.now()
        candidates.entries.removeIf { it.value.second < now - FORGET_CANDIDATE_MS }
        unreachable.entries.removeIf { it.value <= now }
        val reachable = candidates.values.map { it.first }.filter { it.id !in unreachable }
        return table.wanted(verified() + reachable)
    }

    private fun missing(): List<Peer> = wanted().filter { links[it.id] == null }

    private suspend fun openWanted() =
        coroutineScope {
            for (peer in missing()) launch { open(peer) }
        }

    private suspend fun open(peer: Peer) {
        if (links.open(peer.host, peer.port, expected = peer.id) == null) {
            candidates -= peer.id
            unreachable[peer.id] = runtime.now() + UNREACHABLE_MS
        } else {
            candidates -= peer.id
            lost -= peer.id
        }
    }

    /** Looks up one of the further fingers. The answer becomes a candidate like any other. */
    private suspend fun findFinger() {
        val fingers = table.fingers(table.successor ?: return).toList()
        if (fingers.isEmpty()) return
        val exponent = fingers[round % fingers.size]
        overlay.find(self.key + (1UL shl exponent))?.nodes?.firstOrNull()?.let { learn(listOf(it)) }
    }

    private suspend fun tryLost() {
        lost.entries.removeIf { it.value.second < runtime.now() }
        val (peer, _) = lost.values.randomOrNull(runtime.random) ?: return
        val answering = links.probe(peer.host, peer.port)
        if (answering?.id == peer.id) {
            unreachable -= peer.id
            learn(listOf(peer))
            // A link is opened even if there are better neighbours, so that both parts of a split network meet again.
            open(peer)
        } else if (answering != null) {
            // Another node has the address by now, and no two can have it. So the lost one is never coming back.
            lost -= peer.id
        }
    }

    private fun closeUnwanted() {
        val now = runtime.now()
        val wanted = (wanted() + table.wanted(verified())).map { it.id }.toSet()
        val unwanted = links.all.filter { it.openedHere && it.peer.id !in wanted }.map { it.peer.id }
        unwantedSince.keys.retainAll(unwanted.toSet())
        for (id in unwanted) {
            if (now - unwantedSince.getOrPut(id) { now } > KEEP_UNWANTED_MS) links.close(id)
        }
    }

    fun printNeighbours() {
        val neighbours = links.all.map { it.peer.id }.toSet()
        if (neighbours != printed) {
            printed = neighbours
            log.neighbours(self.id, neighbours.sorted())
        }
    }

    companion object {
        /** Enough to name a complete replica group even if some of the nodes have just died. */
        const val MAX_SUCCESSORS = 10
        const val ROUND_MS = 1_000L
        const val AROUND = 5
        const val JOIN_LIMIT_MS = 20_000L
        const val JOIN_PAUSE_MS = 200L
        const val EXCHANGE_LIMIT_MS = 2_500L
        const val UNREACHABLE_MS = 5_000L
        const val FORGET_CANDIDATE_MS = 30_000L
        const val KEEP_UNWANTED_MS = 10_000L
        const val MAX_CANDIDATES = 200
        const val MAX_LOST = 100
        const val REMEMBER_LOST_MS = 60 * 60 * 1_000L
        const val LOST_EVERY = 5
    }
}
