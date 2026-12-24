package io.github.luka380.peermarket.node.discovery

import io.github.luka380.peermarket.node.config.ConfigError
import java.io.BufferedReader
import java.io.Closeable
import java.io.IOException
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.nio.file.Path
import java.util.concurrent.Executors
import kotlin.concurrent.thread
import kotlin.io.path.exists
import kotlin.io.path.moveTo
import kotlin.io.path.readText
import kotlin.io.path.writeText

/**
 * Introduces newcomers to a random member of the network and is not needed for anything else. It does not know how the
 * network is organised, and running networks do not notice when it is gone.
 *
 * With [file] it still knows the members after a restart. Without, it would let the next newcomer start another network.
 */
class BootstrapServer(
    host: String,
    port: Int,
    private val file: Path? = null,
    private val now: () -> Long = { System.nanoTime() / 1_000_000 },
    private val isReachable: (Contact) -> Boolean = ::canConnect,
) : Closeable {
    private val socket = ServerSocket(port, BACKLOG, InetAddress.getByName(host))
    private val workers = Executors.newFixedThreadPool(WORKERS)
    private val contacts = LinkedHashSet(load())
    private var starting: Long? = null

    val port: Int get() = socket.localPort

    fun start() {
        thread(name = "bootstrap") {
            while (!socket.isClosed) {
                try {
                    val client = socket.accept()
                    workers.execute { client.use(::serve) }
                } catch (_: IOException) {
                    // Closed, or a client that was gone before it was served.
                }
            }
        }
    }

    private fun serve(client: Socket) {
        try {
            client.soTimeout = LIMIT_MS
            val line = client.getInputStream().bufferedReader().readLimitedLine() ?: return
            val reply = answer(bootstrapJson.decodeFromString<BootstrapRequest>(line)) ?: return
            client.getOutputStream().write((bootstrapJson.encodeToString(reply) + "\n").toByteArray())
        } catch (_: IOException) {
            // The client has given up.
        } catch (_: IllegalArgumentException) {
            // Not a request. The connection is closed without an answer.
        }
    }

    fun answer(request: BootstrapRequest): BootstrapReply? =
        when (request) {
            is Register -> {
                synchronized(this) {
                    starting = null
                    contacts += request.contact
                    if (contacts.size > MAX_CONTACTS) contacts -= contacts.first()
                    save()
                }
                null
            }

            is Join -> refer(request.failed.take(MAX_FAILED).toSet())
        }

    private fun refer(failed: Set<Contact>): BootstrapReply {
        // One node that cannot reach another may be mistaken, so the server looks for itself.
        val gone = failed.filter { synchronized(this) { it in contacts } && !isReachable(it) }
        return synchronized(this) {
            if (contacts.removeAll(gone.toSet())) save()
            val contact = (contacts - failed).randomOrNull() ?: contacts.randomOrNull()
            val started = starting
            when {
                contact != null -> Referral(contact)
                started != null && now() - started < START_LIMIT_MS -> Wait
                else -> StartNetwork.also { starting = now() }
            }
        }
    }

    private fun load(): List<Contact> =
        try {
            if (file == null || !file.exists()) emptyList() else bootstrapJson.decodeFromString(file.readText())
        } catch (e: IllegalArgumentException) {
            throw ConfigError("$file is not a list of contacts: ${e.message}")
        }

    private fun save() {
        if (file == null) return
        // Never leaves half a file behind, even if the process is killed at this moment.
        val draft = file.resolveSibling("${file.fileName}.new")
        draft.writeText(bootstrapJson.encodeToString(contacts.toList()))
        draft.moveTo(file, overwrite = true)
    }

    override fun close() {
        socket.close()
        workers.shutdownNow()
    }

    private companion object {
        const val BACKLOG = 50
        const val WORKERS = 8
        const val LIMIT_MS = 3_000
        const val MAX_CONTACTS = 1_000
        const val MAX_FAILED = 20
        const val START_LIMIT_MS = 10_000L

        fun canConnect(contact: Contact): Boolean =
            try {
                Socket().use { it.connect(InetSocketAddress(contact.host, contact.port), 1_000) }
                true
            } catch (_: IOException) {
                false
            } catch (_: IllegalArgumentException) {
                false
            }
    }
}

private const val MAX_LINE = 8_192

/** Reads one line, or null if there is none or it is too long to be a real message. */
internal fun BufferedReader.readLimitedLine(): String? {
    val line = StringBuilder()
    while (line.length <= MAX_LINE) {
        val char = read()
        if (char < 0) return null
        if (char == '\n'.code) return line.toString()
        line.append(char.toChar())
    }
    return null
}
