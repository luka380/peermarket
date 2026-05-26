package org.example.peermarket.node.transport

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import org.example.peermarket.shared.id.UuidV7
import org.example.peermarket.shared.proto.Envelope
import org.example.peermarket.shared.proto.FrameType
import org.example.peermarket.shared.proto.PingBody

class Heartbeat(
    private val scope: CoroutineScope,
    private val periodMs: Long,
    private val selfNodeId: String,
    private val send: suspend (PeerAddress, Envelope) -> Unit,
    private val peersSnapshot: () -> Collection<PeerAddress>,
    private val currentLamport: () -> Long,
    private val currentEpoch:   () -> Long,
) {
    fun start(): Job = scope.launch {
        var seq = 0L
        while (isActive) {
            seq++
            val now = currentLamport()
            val ep  = currentEpoch()
            peersSnapshot().forEach { peer ->
                val body: JsonElement = Json.Default.encodeToJsonElement(
                    PingBody.serializer(),
                    PingBody(seq),
                )
                send(
                    peer,
                    Envelope(
                        type = FrameType.PING,
                        msgId = UuidV7.newString(),
                        from = selfNodeId,
                        to = peer.nodeId,
                        lamport = now, epoch = ep, ttl = 1,
                        body = body,
                    ),
                )
            }
            delay(periodMs)
        }
    }
}
