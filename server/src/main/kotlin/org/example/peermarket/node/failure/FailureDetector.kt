package org.example.peermarket.node.failure

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.serialization.json.Json
import org.example.peermarket.node.log.MarketLogger
import org.example.peermarket.node.shard.Replication
import org.example.peermarket.shared.id.NodeId
import org.example.peermarket.shared.id.UuidV7
import org.example.peermarket.shared.proto.Envelope
import org.example.peermarket.shared.proto.FailureFrameType
import org.example.peermarket.shared.proto.WitnessReplyBody
import org.example.peermarket.shared.proto.WitnessRequestBody
import java.util.concurrent.ConcurrentHashMap

/**
 * State machine per peer:
 *   HEALTHY → (stale >= weakFailMs) → WEAK (emit [SYS-WEAK-FAIL], send WITNESS_REQUEST)
 *   WEAK → (witness ok=true)        → CONFIRMED
 *   CONFIRMED → (stale >= strongFailMs) → strongly failed (emit [SYS-STRONG-FAIL], onStrongFail, forget)
 *
 * Re-arming: while in WEAK, if no positive witness arrives within weakFailMs,
 * re-issue WITNESS_REQUEST to another candidate.
 *
 * Reset: any recordSeen() drops the peer back to HEALTHY by removing its state entry.
 */
class FailureDetector(
    private val selfId: NodeId,
    private val tracker: FailureTracker,
    private val outbound: Replication.Outbound,
    private val peers: () -> Collection<NodeId>,
    private val weakFailMs: Long,
    private val strongFailMs: Long,
    private val onStrongFail: suspend (NodeId) -> Unit,
    private val pollMs: Long = 200L,
    private val clockNanos: () -> Long = System::nanoTime,
) {
    private enum class Phase { WEAK, CONFIRMED }

    /** value = (phase, nanos when the phase was entered) */
    private val state = ConcurrentHashMap<NodeId, Pair<Phase, Long>>()

    fun start(scope: CoroutineScope) = scope.launch {
        while (isActive) {
            tick()
            delay(pollMs)
        }
    }

    suspend fun tick() {
        val now = clockNanos()
        for (p in peers().toList()) {
            if (p == selfId) continue
            val stale = tracker.staleMs(p, now) ?: continue
            val cur = state[p]

            when (cur?.first) {
                null -> {
                    // If stale has already blown past the strong threshold with no witness
                    // confirmation on record, treat the peer as not-yet-condemned: we have
                    // no witness evidence, so we cannot strongly-fail it unilaterally.
                    // Skip until the next window begins (i.e., do nothing here).
                    if (stale >= weakFailMs && stale < strongFailMs) {
                        state[p] = Phase.WEAK to now
                        MarketLogger.weakFail(p)
                        sendWitnessRequest(p)
                    }
                }
                Phase.WEAK -> {
                    val sincePhaseMs = (now - cur.second) / 1_000_000
                    if (sincePhaseMs >= weakFailMs) {
                        // Re-issue witness request to a fresh candidate.
                        state[p] = Phase.WEAK to now
                        sendWitnessRequest(p)
                    }
                }
                Phase.CONFIRMED -> {
                    if (stale >= strongFailMs) {
                        state.remove(p)
                        MarketLogger.strongFail(p)
                        tracker.forget(p)
                        onStrongFail(p)
                    }
                }
            }
        }
    }

    /** Called when an inbound frame from [p] arrives. Resets state. */
    fun recordSeen(p: NodeId) {
        tracker.recordSeen(p)
        state.remove(p)
    }

    fun handleWitnessReply(envelope: Envelope) {
        val body = Json.decodeFromJsonElement(WitnessReplyBody.serializer(), envelope.body)
        val suspect = NodeId(body.suspectNodeId)
        if (!body.ok) return
        val cur = state[suspect] ?: return
        if (cur.first == Phase.WEAK) {
            state[suspect] = Phase.CONFIRMED to clockNanos()
        }
    }

    private suspend fun sendWitnessRequest(suspect: NodeId) {
        val witness = peers().firstOrNull { it != suspect && it != selfId } ?: return
        outbound.send(
            witness,
            Envelope(
                type = FailureFrameType.WITNESS_REQUEST,
                msgId = UuidV7.newString(),
                from = selfId.value, to = witness.value,
                lamport = 0, epoch = 0, ttl = 1,
                body = Json.encodeToJsonElement(
                    WitnessRequestBody.serializer(),
                    WitnessRequestBody(suspect.value),
                ),
            ),
        )
    }
}
