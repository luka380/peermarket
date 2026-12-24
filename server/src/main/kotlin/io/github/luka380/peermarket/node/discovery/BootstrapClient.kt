package io.github.luka380.peermarket.node.discovery

import io.github.luka380.peermarket.node.config.Address
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.IOException
import java.net.InetSocketAddress
import java.net.Socket

class BootstrapClient(private val address: Address) {
    /** Returns null if the server cannot be reached. */
    suspend fun join(failed: Collection<Contact>): BootstrapReply? =
        talk(Join(failed.toList())) { socket ->
            socket.getInputStream().bufferedReader().readLimitedLine()?.let {
                bootstrapJson.decodeFromString<BootstrapReply>(it)
            }
        }

    /** Returns false if the server cannot be reached. */
    suspend fun register(contact: Contact): Boolean = talk(Register(contact)) { true } ?: false

    private suspend fun <T> talk(request: BootstrapRequest, read: (Socket) -> T?): T? =
        withContext(Dispatchers.IO) {
            try {
                Socket().use { socket ->
                    socket.connect(InetSocketAddress(address.host, address.port), LIMIT_MS)
                    socket.soTimeout = LIMIT_MS
                    socket.getOutputStream().write((bootstrapJson.encodeToString(request) + "\n").toByteArray())
                    read(socket)
                }
            } catch (_: IOException) {
                null
            } catch (_: IllegalArgumentException) {
                // Something else answers at this address.
                null
            }
        }

    private companion object {
        const val LIMIT_MS = 5_000
    }
}
