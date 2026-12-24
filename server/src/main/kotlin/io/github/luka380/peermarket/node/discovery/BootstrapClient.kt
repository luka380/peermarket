package io.github.luka380.peermarket.node.discovery

import io.github.luka380.peermarket.node.config.Address
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.IOException
import java.net.InetSocketAddress
import java.net.Socket

/** The way to a bootstrap server. */
fun interface Bootstrap {
    /** Returns null if the server cannot be reached. */
    suspend fun ask(request: BootstrapRequest): BootstrapReply?
}

class BootstrapClient(private val address: Address) : Bootstrap {
    override suspend fun ask(request: BootstrapRequest): BootstrapReply? =
        withContext(Dispatchers.IO) {
            try {
                Socket().use { socket ->
                    socket.connect(InetSocketAddress(address.host, address.port), LIMIT_MS)
                    // The server may have to look for several nodes before it answers.
                    socket.soTimeout = LIMIT_MS
                    socket.getOutputStream().write((bootstrapJson.encodeToString(request) + "\n").toByteArray())
                    socket.getInputStream().bufferedReader().readLimitedLine()
                        ?.let { bootstrapJson.decodeFromString<BootstrapReply>(it) }
                }
            } catch (_: IOException) {
                null
            } catch (_: IllegalArgumentException) {
                // Something else answers at this address.
                null
            }
        }

    private companion object {
        const val LIMIT_MS = 8_000
    }
}
