package io.github.luka380.peermarket.harness

import io.ktor.client.HttpClient
import io.ktor.client.engine.cio.CIO
import io.ktor.client.plugins.websocket.DefaultClientWebSocketSession
import io.ktor.client.plugins.websocket.WebSockets as ClientWebSockets
import io.ktor.client.plugins.websocket.webSocketSession
import io.ktor.http.HttpMethod
import io.ktor.serialization.kotlinx.json.json
import io.ktor.server.application.install
import io.ktor.server.engine.embeddedServer
import io.ktor.server.netty.Netty
import io.ktor.server.plugins.contentnegotiation.ContentNegotiation
import io.ktor.server.response.respondText
import io.ktor.server.routing.get
import io.ktor.server.routing.routing
import io.ktor.server.websocket.WebSockets
import io.ktor.server.websocket.pingPeriod
import io.ktor.server.websocket.timeout
import io.ktor.server.websocket.webSocket
import io.ktor.websocket.Frame
import io.ktor.websocket.close
import io.ktor.websocket.readText
import io.ktor.websocket.send
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.consumeEach
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.net.InetAddress
import java.util.concurrent.ConcurrentHashMap
import javax.jmdns.JmDNS
import javax.jmdns.ServiceEvent
import javax.jmdns.ServiceListener
import kotlin.time.Duration.Companion.seconds

/**
 * Harness sidecar.
 *
 * Runs inside the docker bridge network alongside the cluster nodes, so it can
 * actually receive multicast (which doesn't bridge from Docker Desktop's VM
 * back out to the macOS host). Exposes a single TCP port (default 7700) to the
 * outside world; that port does two jobs:
 *
 *   1. GET  /peers                             → current mDNS-discovered set
 *      (JSON array of {nodeId, host, port, controlPort}).
 *   2. WS   /tunnel/{host}/{port}/{path...}    → transparent WebSocket proxy.
 *      The client opens a WS to this URL; the harness opens a parallel WS to
 *      ws://{host}:{port}/{path} inside the bridge and pipes Frames both ways.
 *
 * The GUI on the host therefore needs exactly one TCP socket reachable
 * (127.0.0.1:7700) — every cluster /control endpoint becomes reachable
 * through it as if the GUI were a container on the bridge.
 */

@Serializable
data class HarnessPeer(
    val nodeId: String,
    val host: String,
    val port: Int,
    val controlPort: Int = 0,
)

private val peers = ConcurrentHashMap<String, HarnessPeer>()  // keyed by nodeId
private val log = org.slf4j.LoggerFactory.getLogger("harness")

fun main() {
    val listenPort = System.getenv("HARNESS_PORT")?.toIntOrNull() ?: 7700
    val serviceType = System.getenv("HARNESS_SERVICE_TYPE") ?: "_peermarket._tcp.local."

    log.info("starting harness on :$listenPort, browsing $serviceType")

    startMdnsBrowser(serviceType)
    startHttp(listenPort)
}

private fun startMdnsBrowser(serviceType: String) {
    val jmdns = JmDNS.create(InetAddress.getLocalHost())
    jmdns.addServiceListener(serviceType, object : ServiceListener {
        override fun serviceAdded(event: ServiceEvent) {
            // First touch — info is incomplete; request resolution.
            jmdns.requestServiceInfo(event.type, event.name, true)
        }
        override fun serviceRemoved(event: ServiceEvent) {
            val nodeId = event.info?.getPropertyString("nodeId")
            if (nodeId != null) {
                peers.remove(nodeId)
                log.info("removed {} ({} peers left)", nodeId.take(12), peers.size)
            }
        }
        override fun serviceResolved(event: ServiceEvent) {
            val info = event.info ?: return
            val nodeId = info.getPropertyString("nodeId") ?: return
            val host = info.hostAddresses.firstOrNull() ?: return
            val controlPort = info.getPropertyString("controlPort")?.toIntOrNull() ?: 0
            peers[nodeId] = HarnessPeer(
                nodeId = nodeId, host = host, port = info.port, controlPort = controlPort,
            )
            log.info("resolved {} @ {}:{} ctl={} (total {})", nodeId.take(12), host, info.port, controlPort, peers.size)
        }
    })
    Runtime.getRuntime().addShutdownHook(Thread { runCatching { jmdns.close() } })
}

private fun startHttp(listenPort: Int) {
    val http = HttpClient(CIO) { install(ClientWebSockets) }
    embeddedServer(Netty, port = listenPort, host = "0.0.0.0") {
        install(WebSockets) {
            pingPeriod = 15.seconds
            timeout = 60.seconds
        }
        install(ContentNegotiation) { json() }
        routing {
            get("/peers") {
                val list = peers.values.toList()
                call.respondText(
                    Json.encodeToString(kotlinx.serialization.builtins.ListSerializer(HarnessPeer.serializer()), list),
                    io.ktor.http.ContentType.Application.Json,
                )
            }
            webSocket("/tunnel/{host}/{port}/{path...}") {
                val targetHost = call.parameters["host"] ?: run { close(); return@webSocket }
                val targetPort = call.parameters["port"]?.toIntOrNull() ?: run { close(); return@webSocket }
                val pathSegs = call.parameters.getAll("path").orEmpty()
                val targetPath = "/" + pathSegs.joinToString("/")
                log.info("tunnel: → ws://{}:{}{}", targetHost, targetPort, targetPath)
                val target: DefaultClientWebSocketSession = runCatching {
                    http.webSocketSession(
                        method = HttpMethod.Get,
                        host = targetHost, port = targetPort, path = targetPath,
                    )
                }.onFailure {
                    log.warn("tunnel: dial to {}:{}{} failed: {}", targetHost, targetPort, targetPath, it.message)
                    close()
                    return@webSocket
                }.getOrThrow()

                try {
                    coroutineScope {
                        // GUI (this WS) → target
                        launch {
                            try {
                                incoming.consumeEach { f -> target.send(f.copy()) }
                            } catch (_: Throwable) { /* socket gone */ }
                            runCatching { target.close() }
                        }
                        // Target → GUI
                        launch {
                            try {
                                target.incoming.consumeEach { f -> send(f.copy()) }
                            } catch (_: Throwable) { /* socket gone */ }
                            runCatching { close() }
                        }
                    }
                } finally {
                    runCatching { target.close() }
                }
            }
        }
    }.start(wait = true)
}

// (Frame.copy() is provided by ktor-websockets — used inline above.)
