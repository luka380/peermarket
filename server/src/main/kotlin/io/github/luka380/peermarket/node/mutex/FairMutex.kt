package io.github.luka380.peermarket.node.mutex

import io.github.luka380.peermarket.node.NodeRuntime
import io.github.luka380.peermarket.node.config.Settings
import io.github.luka380.peermarket.node.shard.ShardDirectory
import io.github.luka380.peermarket.node.topology.Overlay
import io.github.luka380.peermarket.shared.ItemId
import io.github.luka380.peermarket.shared.NodeId
import io.github.luka380.peermarket.shared.Shards
import io.github.luka380.peermarket.shared.Ticket
import io.github.luka380.peermarket.shared.protocol.LockAnnounce
import io.github.luka380.peermarket.shared.protocol.LockLeave
import io.github.luka380.peermarket.shared.protocol.LockReply
import io.github.luka380.peermarket.shared.protocol.LockRequest
import io.github.luka380.peermarket.shared.protocol.LockWaiting
import io.github.luka380.peermarket.shared.protocol.Refused
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeoutOrNull

/**
 * One buyer at a time per listing, in the order of their Lamport timestamps.
 *
 * This is the algorithm of Ricart and Agrawala: a buyer asks the others for permission, and whoever uses the listing
 * or has an earlier ticket lets it wait for the answer until it is done. Asking every node of the network would be
 * slow and would fail with the first dead node. So buyers announce themselves to the replicas of the listing, and ask
 * only those who have done the same. Both announcements reach a majority, so at least one replica sees both buyers,
 * and the later of the two learns of the other.
 *
 * An announcement has to be renewed. That of a buyer that has died expires, and the others stop waiting for it.
 */
class FairMutex(
    private val self: NodeId,
    private val runtime: NodeRuntime,
    private val settings: Settings,
    private val overlay: Overlay,
    private val directory: ShardDirectory,
) {
    private inner class Request(val item: ItemId, val ticket: Ticket) {
        var holding = false

        /** Null until the announcement has reached a majority. Then those whose permission is still missing. */
        var missing: MutableSet<NodeId>? = null

        /** Buyers with an earlier ticket that asked before the announcement had reached a majority. */
        val early = HashSet<NodeId>()
        val postponed = HashMap<NodeId, Ticket>()
        val turn = CompletableDeferred<Unit>()
        var lastMajority = runtime.now()
        lateinit var renewal: Job

        fun enterIfAllowed() {
            if (missing?.isEmpty() == true && !turn.isCompleted) {
                holding = true
                turn.complete(Unit)
            }
        }
    }

    private val requests = HashMap<ItemId, Request>()

    /**
     * Waits for the turn of [ticket]. Returns false if the replicas could not be reached for [patienceMs]. The caller
     * must call [leave] in either case.
     */
    suspend fun enter(item: ItemId, ticket: Ticket, patienceMs: Long): Boolean {
        check(item !in requests) { "this node already waits for $item" }
        val request = Request(item, ticket)
        requests[item] = request
        request.renewal =
            runtime.launch {
                while (true) {
                    announce(request)
                    delay(if (request.missing == null) RETRY_MS else renewalPause())
                }
            }
        while (withTimeoutOrNull(patienceMs / 4) { request.turn.await() } == null) {
            if (runtime.now() - request.lastMajority > patienceMs) return false
        }
        return true
    }

    /** Ends the turn, or gives it up, and lets the next buyer go on. */
    fun leave(item: ItemId) {
        val request = requests.remove(item) ?: return
        request.renewal.cancel()
        for ((buyer, ticket) in request.postponed) overlay.tell(buyer, LockReply(item, ticket, granted = true))
        directory[item]?.members?.forEach { overlay.tell(it.id, LockLeave(Shards.of(item), item, request.ticket)) }
    }

    /** Another buyer asks for permission. */
    fun answer(from: NodeId, question: LockRequest): LockReply {
        val own = requests[question.item]
        val granted = own == null || (!own.holding && question.ticket < own.ticket)
        if (own != null && granted) {
            // The other one goes first, so this node now needs its permission too.
            own.missing?.also { if (it.add(from)) requestPermission(own, from) } ?: own.early.add(from)
        } else if (own != null) {
            own.postponed[from] = question.ticket
        }
        return LockReply(question.item, question.ticket, granted)
    }

    /** The answer to a postponed question arrives. */
    fun onReply(from: NodeId, reply: LockReply) {
        val request = requests[reply.item]?.takeIf { it.ticket == reply.ticket } ?: return
        if (reply.granted) {
            request.early -= from
            request.missing?.remove(from)
            request.enterIfAllowed()
        }
    }

    private suspend fun announce(request: Request) {
        val shard = Shards.of(request.item)
        val group = directory[shard] ?: return
        val asked = request.missing?.toSet().orEmpty()
        val question = LockAnnounce(shard, group.epoch, request.item, request.ticket)
        val answers =
            overlay.askAll(group.members.map { it.id }, question) { answers ->
                answers.count { it.message is LockWaiting } >= group.majority
            }.map { it.message }
        answers.filterIsInstance<Refused>().forEach { refused -> refused.group?.let(directory::learn) }
        val waiting = answers.filterIsInstance<LockWaiting>()
        if (waiting.size < group.majority) return
        request.lastMajority = runtime.now()

        val others = waiting.flatMap { it.tickets }.map { it.buyer }.toSet() - self
        val missing = request.missing
        if (missing == null) {
            request.missing = (others + request.early).toMutableSet()
        } else {
            // Those who no longer renew their announcement have died or are cut off.
            missing.removeAll(asked - others)
        }
        request.enterIfAllowed()
        if (!request.holding) request.missing?.forEach { requestPermission(request, it) }
    }

    private fun requestPermission(request: Request, buyer: NodeId) {
        runtime.launch {
            val reply = overlay.ask(buyer, LockRequest(request.item, request.ticket), renewalPause())
            if (reply is LockReply && requests[request.item] === request) onReply(buyer, reply)
        }
    }

    private fun renewalPause(): Long = (settings.strongFailMs / 5).coerceAtMost(1_000)

    private companion object {
        const val RETRY_MS = 200L
    }
}
