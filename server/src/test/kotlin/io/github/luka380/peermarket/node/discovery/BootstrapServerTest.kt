package io.github.luka380.peermarket.node.discovery

import io.github.luka380.peermarket.node.config.Address
import io.github.luka380.peermarket.node.config.ConfigError
import kotlinx.coroutines.runBlocking
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.nio.file.Path
import kotlin.io.path.createDirectory
import kotlin.io.path.createTempDirectory
import kotlin.io.path.writeText
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull

/** The bootstrap server with real sockets and a real file. */
class BootstrapServerTest {
    private val self = Contact("127.0.0.1", 9)
    private val printed = ArrayList<String>()

    private fun <T> withServer(file: Path? = null, block: suspend (BootstrapServer, BootstrapClient) -> T): T =
        BootstrapServer("127.0.0.1", 0, file, printed::add).use { server ->
            server.start()
            runBlocking { block(server, BootstrapClient(Address("127.0.0.1", server.port))) }
        }

    private fun withFolder(block: (Path) -> Unit) {
        val folder = createTempDirectory()
        try {
            block(folder)
        } finally {
            folder.toFile().deleteRecursively()
        }
    }

    @Test
    fun `it answers over the network and survives nonsense`() =
        withServer { server, client ->
            val contact = Contact("127.0.0.1", 1)
            assertEquals(Registered, client.ask(Register(contact, "net")))
            for (nonsense in listOf("hello\n", "{\"type\":\"JOIN\",\"failed\":7}\n", "x".repeat(20_000) + "\n")) {
                Socket("127.0.0.1", server.port).use { socket ->
                    socket.soTimeout = 5_000
                    socket.getOutputStream().write(nonsense.toByteArray())
                    val answer = runCatching { socket.getInputStream().read() }.getOrDefault(-1)
                    assertEquals(-1, answer, "no answer to $nonsense")
                }
            }
            assertEquals(Referral(contact), client.ask(Join(self)))
        }

    @Test
    fun `it looks for itself, and tells a closed port from a silent machine`() =
        withServer { _, client ->
            val closed = ServerSocket(0, 1, InetAddress.getLoopbackAddress()).use { Contact("127.0.0.1", it.localPort) }
            client.ask(Register(closed, "net"))
            assertEquals(StartNetwork, client.ask(Join(self, listOf(closed))))
            // Accepts connections and then says nothing, like a process that has been stopped for a while.
            ServerSocket(0, 1, InetAddress.getLoopbackAddress()).use { silent ->
                val contact = Contact("127.0.0.1", silent.localPort)
                client.ask(Register(contact, "net"))
                assertEquals(Unreachable(1), client.ask(Join(self, listOf(contact))))
            }
            assertEquals(1, printed.count { "none of the 1 known nodes can be reached" in it })
        }

    @Test
    fun `after a restart it still knows the network`() =
        withFolder { folder ->
            val file = folder.resolve("contacts")
            val contact = Contact("127.0.0.1", 1)
            withServer(file) { _, client -> client.ask(Register(contact, "net")) }
            withServer(file) { _, client -> assertEquals(Referral(contact), client.ask(Join(self))) }
            file.writeText("nonsense")
            assertFailsWith<ConfigError> { withServer(file) { _, _ -> } }
        }

    @Test
    fun `a file that cannot be written is reported, at the start and later`() =
        withFolder { folder ->
            val error = assertFailsWith<ConfigError> { withServer(folder.resolve("missing/contacts")) { _, _ -> } }
            assertEquals("${folder.resolve("missing/contacts")} cannot be written: NoSuchFileException", error.message)

            val inside = folder.resolve("inside").createDirectory()
            withServer(inside.resolve("contacts")) { _, client ->
                inside.toFile().deleteRecursively()
                repeat(2) { assertEquals(Registered, client.ask(Register(Contact("127.0.0.1", 1), "net"))) }
            }
            assertEquals(1, printed.count { "cannot be written, so the contacts are lost with a restart" in it })
        }

    @Test
    fun `a missing server is no reason to fail`() {
        val port = withServer { server, _ -> server.port }
        assertNull(runBlocking { BootstrapClient(Address("127.0.0.1", port)).ask(Join(self)) })
    }
}
