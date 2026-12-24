package io.github.luka380.peermarket.node.failure

import io.github.luka380.peermarket.node.NodeRuntime
import io.github.luka380.peermarket.node.config.Settings
import io.github.luka380.peermarket.node.log.EventLog
import io.github.luka380.peermarket.shared.NodeId
import io.github.luka380.peermarket.shared.Peer

/**
 * Notices nodes that have died, in two phases. A node that has been silent for the weak limit is suspected, and
 * another node is asked to look for itself. Only if that node cannot reach it either, and it stays silent until the
 * strong limit, is it given up.
 */
class FailureDetector(
    private val runtime: NodeRuntime,
    private val settings: Settings,
    private val log: EventLog,
    /** The nodes that matter to this node right now. */
    private val watched: () -> Collection<Peer>,
    private val ping: (Peer) -> Unit,
    /** Asks another node about a suspect: true if it is alive, false if not, null if nobody could be asked. */
    private val askWitness: suspend (Peer) -> Boolean?,
    private val onDead: (Peer) -> Unit,
) {
    private class Watch(var lastHeard: Long) {
        var suspected = false
        var confirmedAt: Long? = null
        var asking = false
        var nextQuestion = 0L
    }

    private val watches = HashMap<NodeId, Watch>()
    private val dead = HashMap<NodeId, Long>()
    private var lastCheck = runtime.now()
    private var nextPing = 0L

    fun isSuspected(id: NodeId): Boolean = watches[id]?.suspected == true || id in dead

    /** True for a node that was given up and has not been heard of since. */
    fun isDead(id: NodeId): Boolean = id in dead

    fun heard(id: NodeId) {
        dead -= id
        watches[id]?.apply {
            lastHeard = runtime.now()
            suspected = false
            confirmedAt = null
        }
    }

    fun heardWithin(id: NodeId, milliseconds: Long): Boolean =
        watches[id]?.let { runtime.now() - it.lastHeard <= milliseconds } ?: false

    fun check() {
        val now = runtime.now()
        val pause = now - lastCheck
        lastCheck = now
        // This node itself was stopped for a while, so the silence says nothing about the others.
        if (pause > settings.weakFailMs / 2) watches.values.forEach { it.lastHeard += pause }

        val peers = watched().associateBy { it.id }
        watches.keys.retainAll(peers.keys)
        dead.entries.removeIf { it.key !in peers && it.value < now - FORGET_DEAD_MS }
        if (now >= nextPing) {
            nextPing = now + settings.heartbeatMs
            peers.values.forEach(ping)
        }
        for (peer in peers.values) {
            if (peer.id !in dead) examine(peer, watches.getOrPut(peer.id) { Watch(now) }, now)
        }
    }

    private fun examine(peer: Peer, watch: Watch, now: Long) {
        val silence = now - watch.lastHeard
        if (silence < settings.weakFailMs) return
        if (!watch.suspected) {
            watch.suspected = true
            log.weakFail(peer.id)
        }
        // The confirmation must be recent: the suspect may have been back in the meantime.
        val confirmed = watch.confirmedAt?.let { now - it <= settings.weakFailMs } ?: false
        if (confirmed && silence >= settings.strongFailMs) {
            watches -= peer.id
            dead[peer.id] = now
            log.strongFail(peer.id)
            onDead(peer)
        } else if (!watch.asking && now >= watch.nextQuestion) {
            question(peer, watch)
        }
    }

    private fun question(peer: Peer, watch: Watch) {
        watch.asking = true
        runtime.launch {
            val alive = askWitness(peer)
            watch.asking = false
            watch.nextQuestion = runtime.now() + settings.weakFailMs / 4
            watch.confirmedAt = if (alive == false && watch.suspected) runtime.now() else null
        }
    }

    companion object {
        const val CHECK_MS = 200L
        const val FORGET_DEAD_MS = 10 * 60 * 1_000L
    }
}
