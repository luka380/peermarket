package io.github.luka380.peermarket.node.discovery

import io.github.luka380.peermarket.node.config.Address
import io.github.luka380.peermarket.node.config.ConfigError
import kotlinx.coroutines.runBlocking
import java.net.Socket
import java.nio.file.Path
import kotlin.io.path.createTempDirectory
import kotlin.io.path.writeText
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

class BootstrapServerTest {
    private val a = Contact("10.0.0.1", 1)
    private val b = Contact("10.0.0.2", 2)
    private var time = 0L
    private val unreachable = HashSet<Contact>()

    private fun <T> withServer(file: Path? = null, block: suspend (BootstrapServer) -> T): T =
        BootstrapServer("127.0.0.1", 0, file, { time }, { it !in unreachable }).use { runBlocking { block(it) } }

    @Test
    fun `only one of the first nodes starts the network`() =
        withServer { server ->
            assertEquals(StartNetwork, server.answer(Join()))
            assertEquals(Wait, server.answer(Join()))
            time += 11_000
            assertEquals(StartNetwork, server.answer(Join()), "the first one has never come back")
            server.answer(Register(a))
            assertEquals(Referral(a), server.answer(Join()))
        }

    @Test
    fun `newcomers get one contact, and not always the same`() =
        withServer { server ->
            server.answer(Register(a))
            server.answer(Register(b))
            assertEquals(setOf(a, b), List(100) { assertIs<Referral>(server.answer(Join())).contact }.toSet())
        }

    @Test
    fun `a contact is only forgotten if the server cannot reach it either`() =
        withServer { server ->
            server.answer(Register(a))
            assertEquals(Referral(a), server.answer(Join(failed = listOf(a))), "the newcomer may be mistaken")
            unreachable += a
            assertEquals(StartNetwork, server.answer(Join(failed = listOf(a))))
        }

    @Test
    fun `after a restart it still knows the network`() {
        val folder = createTempDirectory()
        val file = folder.resolve("contacts")
        try {
            withServer(file) { it.answer(Register(a)) }
            withServer(file) { server ->
                assertEquals(Referral(a), server.answer(Join()))
                unreachable += a
                assertEquals(StartNetwork, server.answer(Join(failed = listOf(a))))
            }
            withServer(file) { assertEquals(StartNetwork, it.answer(Join()), "it has forgotten the dead one for good") }
            file.writeText("nonsense")
            assertFailsWith<ConfigError> { withServer(file) {} }
        } finally {
            folder.toFile().deleteRecursively()
        }
    }

    @Test
    fun `it answers over the network and survives nonsense`() =
        withServer { server ->
            server.start()
            val client = BootstrapClient(Address("127.0.0.1", server.port))
            assertTrue(client.register(a))
            for (nonsense in listOf("hello\n", "{\"type\":\"JOIN\",\"failed\":7}\n", "x".repeat(20_000) + "\n")) {
                Socket("127.0.0.1", server.port).use { socket ->
                    socket.soTimeout = 5_000
                    socket.getOutputStream().write(nonsense.toByteArray())
                    val answer = runCatching { socket.getInputStream().read() }.getOrDefault(-1)
                    assertEquals(-1, answer, "no answer to $nonsense")
                }
            }
            assertEquals(Referral(a), client.join(emptyList()))
        }

    @Test
    fun `a missing server is no reason to fail`() =
        runBlocking {
            val port = withServer { it.port }
            assertNull(BootstrapClient(Address("127.0.0.1", port)).join(emptyList()))
        }
}
