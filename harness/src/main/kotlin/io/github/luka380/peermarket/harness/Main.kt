package io.github.luka380.peermarket.harness

import io.github.luka380.peermarket.shared.control.ControlAddress
import java.net.BindException
import java.net.InetAddress
import java.net.UnknownHostException
import kotlin.system.exitProcess

private val PORTS = 1..65535

/** Settings: `GATEWAY_SEEDS` (control addresses of some nodes), `GATEWAY_HOST` and `GATEWAY_PORT`. */
fun main() {
    val seeds =
        System.getenv("GATEWAY_SEEDS").orEmpty().split(',').filter { it.isNotBlank() }.map { text ->
            val port =
                text.substringAfterLast(':').trim().toIntOrNull()
                    ?.takeIf { it in PORTS } ?: stop("GATEWAY_SEEDS contains $text, which is not host:port")
            ControlAddress(text.substringBeforeLast(':').trim(), port)
        }
    if (seeds.isEmpty()) {
        stop(
            "GATEWAY_SEEDS is missing: the control addresses of some nodes, like node-1:7901,node-2:7901",
        )
    }
    val host = System.getenv("GATEWAY_HOST") ?: "127.0.0.1"
    val port =
        (System.getenv("GATEWAY_PORT") ?: "7700").toIntOrNull()?.takeIf { it in PORTS }
            ?: stop("GATEWAY_PORT is not a port")
    try {
        InetAddress.getByName(host)
        Gateway(seeds, host, port).start()
    } catch (_: UnknownHostException) {
        stop("GATEWAY_HOST: there is no host named $host")
    } catch (e: BindException) {
        stop("cannot listen on $host:$port: ${e.message}")
    }
    println("gateway listens on $host:$port")
    // The server works in background threads, which do not keep a process alive.
    Thread.currentThread().join()
}

private fun stop(message: String): Nothing {
    System.err.println(message)
    exitProcess(2)
}
