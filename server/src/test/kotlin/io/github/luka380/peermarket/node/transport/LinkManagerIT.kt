package io.github.luka380.peermarket.node.transport

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import io.github.luka380.peermarket.shared.proto.Envelope
import io.github.luka380.peermarket.shared.proto.FrameType
import java.net.ServerSocket
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals

class LinkManagerIT {

    private fun freePort(): Int = ServerSocket(0).use { it.localPort }

    private lateinit var server: PeerServer
    private lateinit var lm: LinkManager
    private lateinit var client: PeerClient

    @AfterTest fun cleanup() = runBlocking {
        if (::lm.isInitialized) lm.closeAll()
        if (::client.isInitialized) client.close()
        if (::server.isInitialized) server.stop()
    }

    @Test fun `client can send and receive an envelope via LinkManager`() = runBlocking {
        val port = freePort()
        val received = CompletableDeferred<Envelope>()

        server = PeerServer(listenPort = port) { env, reply ->
            received.complete(env)
            reply(
                Envelope(
                    type = FrameType.PONG,
                    msgId = "01900000-0000-7000-8000-000000000099",
                    from = "server", to = env.from,
                    lamport = env.lamport + 1, epoch = 0, ttl = 1,
                    body = buildJsonObject { put("ok", true) },
                )
            )
        }
        server.start()

        val replyArrived = CompletableDeferred<Envelope>()
        client = PeerClient()
        lm = LinkManager(
            client,
            LatencyShaper(seed = 1L, baseRange = { 0..0 }, jitter = { 0 }),
            onInbound = { replyArrived.complete(it) },
        )

        val peer = PeerAddress(nodeId = "server", host = "127.0.0.1", port = port)
        lm.connect(peer)
        delay(100)
        lm.send(
            peer,
            Envelope(
                type = FrameType.PING,
                msgId = "01900000-0000-7000-8000-000000000001",
                from = "client", to = "server",
                lamport = 1, epoch = 0, ttl = 1,
                body = buildJsonObject { put("seq", 1) },
            ),
        )

        val gotByServer = withTimeout(5_000) { received.await() }
        assertEquals("PING", gotByServer.type)

        val gotByClient = withTimeout(5_000) { replyArrived.await() }
        assertEquals("PONG", gotByClient.type)
    }
}
