package io.github.luka380.peermarket.node.failure

import io.github.luka380.peermarket.shared.NodeId
import io.github.luka380.peermarket.shared.Peer
import io.github.luka380.peermarket.shared.protocol.WitnessReply
import io.github.luka380.peermarket.shared.protocol.WitnessRequest

/** The second opinion about a suspect. */
class Witness(
    private val detector: () -> FailureDetector,
    private val trusted: () -> List<NodeId>,
    private val ask: suspend (NodeId, WitnessRequest) -> WitnessReply?,
    private val probe: suspend (Peer) -> Boolean,
) {
    private var turn = 0

    /** Asks healthy neighbours in turn, so that one mistaken witness does not decide alone in the long run. */
    suspend fun consult(suspect: Peer): Boolean? {
        val witnesses = trusted().filter { it != suspect.id && !detector().isSuspected(it) }
        if (witnesses.isEmpty()) return null
        return ask(witnesses[turn++ % witnesses.size], WitnessRequest(suspect))?.alive
    }

    /** Somebody asks this node. It knows the answer or tries to reach the suspect directly. */
    suspend fun testify(request: WitnessRequest): WitnessReply =
        WitnessReply(detector().heardWithin(request.suspect.id, RECENT_MS) || probe(request.suspect))

    private companion object {
        const val RECENT_MS = 1_500L
    }
}
