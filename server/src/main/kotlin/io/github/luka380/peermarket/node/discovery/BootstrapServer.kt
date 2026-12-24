package io.github.luka380.peermarket.node.discovery

import io.github.luka380.peermarket.node.config.ConfigError
import io.github.luka380.peermarket.node.transport.Handshake
import io.github.luka380.peermarket.node.transport.WebSocketNetwork
import io.github.luka380.peermarket.shared.NodeId
import io.github.luka380.peermarket.shared.Peer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import java.io.BufferedReader
import java.io.Closeable
import java.io.IOException
import java.net.ConnectException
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
import kotlin.random.Random

/**
 * Introduces newcomers to a random member of the network and is not needed for anything else. Running networks do not
 * notice when it is gone. With [file] it still knows the members after a restart.
 */
class BootstrapServer(
    host: String,
    port: Int,
    private val file: Path? = null,
    private val print: (String) -> Unit = {},
    now: () -> Long = System::currentTimeMillis,
) : Closeable {
    private val scout = Scout()
    private val oneAtATime = Dispatchers.Default.limitedParallelism(1)
    private val saved = load()
    private val book = ContactBook(saved, now, Random.Default, ::save, scout::look)
    private val socket: ServerSocket
    private val workers = Executors.newFixedThreadPool(WORKERS)
    private var printed = ""

    init {
        if (file != null) {
            try {
                write(saved)
            } catch (e: IOException) {
                throw ConfigError("$file cannot be written: ${e.javaClass.simpleName}")
            }
        }
        socket = ServerSocket(port, BACKLOG, InetAddress.getByName(host))
    }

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
            val deadline = System.nanoTime() + LIMIT_MS * 1_000_000L
            val line = client.getInputStream().bufferedReader().readLimitedLine(deadline) ?: return
            val request = bootstrapJson.decodeFromString<BootstrapRequest>(line)
            val reply = runBlocking { withContext(oneAtATime) { book.answer(request) } }
            if (reply is Unreachable) {
                say(
                    "none of the ${reply.known} known nodes can be reached, so a newcomer has to wait. If there is " +
                        "no sign of life for ten minutes, it starts a new network. If they are gone for good, you " +
                        "can start this server again now" + if (file == null) "" else ", without $file",
                )
            }
            client.getOutputStream().write((bootstrapJson.encodeToString(reply) + "\n").toByteArray())
        } catch (_: IOException) {
            // The client has given up.
        } catch (_: IllegalArgumentException) {
            // Not a request. The connection is closed without an answer.
        }
    }

    private fun load(): SavedContacts =
        try {
            if (file == null || !file.exists()) {
                SavedContacts()
            } else {
                bootstrapJson.decodeFromString<SavedContacts>(file.readText())
            }
        } catch (e: IllegalArgumentException) {
            throw ConfigError("$file is not a list of contacts: ${e.message}")
        } catch (e: IOException) {
            throw ConfigError("$file cannot be read: ${e.javaClass.simpleName}")
        }

    /** The server can still do its work without the file, but whoever runs it has to know. */
    private fun save(contacts: SavedContacts) {
        if (file == null) return
        try {
            write(contacts)
        } catch (e: IOException) {
            say("$file cannot be written, so the contacts are lost with a restart: ${e.javaClass.simpleName}")
        }
    }

    @Synchronized
    private fun say(text: String) {
        if (text != printed) print(text)
        printed = text
    }

    /** Never leaves half a file behind, even if the process is killed at this moment. */
    private fun write(contacts: SavedContacts) {
        val draft = file!!.resolveSibling("${file.fileName}.new")
        draft.writeText(bootstrapJson.encodeToString(contacts))
        draft.moveTo(file, overwrite = true)
    }

    override fun close() {
        socket.close()
        workers.shutdownNow()
        scout.close()
    }

    private companion object {
        const val BACKLOG = 50
        const val WORKERS = 8
        const val LIMIT_MS = 3_000
    }
}

/** Finds out whether a member of a network is at an address. */
private class Scout : Closeable {
    private val network = WebSocketNetwork()
    private val self = Peer(NodeId("bootstrap"), "bootstrap", 1)

    suspend fun look(contact: Contact): Sight {
        if (withContext(Dispatchers.IO) { isRefused(contact) }) return Sight.Nobody
        val connection = network.connect(contact.host, contact.port) ?: return Sight.Unclear
        val result = Handshake(self, null) { null }.call(connection, probe = true)
        connection.close()
        return when {
            result !is Handshake.Result.Accepted -> Sight.Unclear
            result.network == null -> Sight.Nobody
            else -> Sight.Member(result.network)
        }
    }

    /** True if the machine itself says that nobody listens there. Any other failure may be a fault of the network. */
    private fun isRefused(contact: Contact): Boolean =
        try {
            Socket().use { it.connect(InetSocketAddress(contact.host, contact.port), CONNECT_LIMIT_MS) }
            false
        } catch (e: ConnectException) {
            "refused" in e.message.orEmpty()
        } catch (_: IOException) {
            false
        } catch (_: IllegalArgumentException) {
            false
        }

    override fun close() = network.close()

    private companion object {
        const val CONNECT_LIMIT_MS = 1_000
    }
}

private const val MAX_LINE = 8_192

/** Reads one line, or null if there is none, or it is too long or takes too long to be a real message. */
internal fun BufferedReader.readLimitedLine(deadlineNanos: Long? = null): String? {
    val line = StringBuilder()
    while (line.length <= MAX_LINE && (deadlineNanos == null || System.nanoTime() < deadlineNanos)) {
        val char = read()
        if (char < 0) return null
        if (char == '\n'.code) return line.toString()
        line.append(char.toChar())
    }
    return null
}
