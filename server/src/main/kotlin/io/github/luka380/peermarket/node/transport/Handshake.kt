package io.github.luka380.peermarket.node.transport

import io.github.luka380.peermarket.shared.Peer
import io.github.luka380.peermarket.shared.protocol.Confirm
import io.github.luka380.peermarket.shared.protocol.Greeting
import io.github.luka380.peermarket.shared.protocol.Hello
import io.github.luka380.peermarket.shared.protocol.MalformedMessage
import io.github.luka380.peermarket.shared.protocol.Rejected
import io.github.luka380.peermarket.shared.protocol.Welcome
import io.github.luka380.peermarket.shared.protocol.Wire
import io.github.luka380.peermarket.shared.protocol.isSensible
import kotlinx.coroutines.withTimeoutOrNull
import java.security.MessageDigest
import java.security.SecureRandom
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

/**
 * Introduces two nodes to each other: HELLO, WELCOME, CONFIRM. With a cluster key, both prove that they know it
 * without sending it, and every later frame carries a code that only somebody with the key can compute.
 */
class Handshake(private val self: Peer, private val clusterKey: String?, private val network: () -> String?) {
    sealed interface Result {
        /** The other side has introduced itself. [network] is null if it has not joined a network yet. */
        class Accepted(val peer: Peer, val network: String?, val frames: FrameSeal?, val probe: Boolean) : Result

        class Failed(val reason: String) : Result
    }

    suspend fun call(connection: Connection, probe: Boolean = false): Result =
        withLimit {
            val hello = Hello(Wire.VERSION, self, network(), newNonce(), probe)
            connection.send(Wire.encode(hello))
            val welcome =
                when (val answer = connection.greeting()) {
                    is Welcome -> answer
                    is Rejected -> return@withLimit Result.Failed(answer.reason)
                    else -> return@withLimit Result.Failed("no answer")
                }
            val session = session(hello, welcome.peer, welcome.nonce)
            when {
                !welcome.peer.isSensible() -> Result.Failed("invalid address")
                welcome.peer.id == self.id -> Result.Failed("this is the node itself")
                session == null && !probe && welcome.proof.isNotEmpty() -> {
                    Result.Failed("the cluster key is missing here (CLUSTER_KEY)")
                }

                !matches(session?.proof("welcome"), welcome.proof) -> Result.Failed("wrong cluster key")
                !fits(welcome.network) -> Result.Failed("belongs to another network")

                else -> {
                    if (!probe) connection.send(Wire.encode(Confirm(session?.proof("confirm").orEmpty())))
                    Result.Accepted(welcome.peer, welcome.network, session?.frames(caller = true), probe)
                }
            }
        }

    suspend fun answer(connection: Connection): Result =
        withLimit {
            suspend fun reject(reason: String): Result {
                connection.send(Wire.encode(Rejected(reason)))
                return Result.Failed(reason)
            }

            val hello = connection.greeting() as? Hello ?: return@withLimit Result.Failed("no greeting")
            if (hello.version != Wire.VERSION) return@withLimit reject("speaks another version")
            if (!hello.peer.isSensible()) return@withLimit reject("invalid address")
            if (hello.peer.id == self.id) return@withLimit reject("this is the node itself")
            if (!fits(hello.network)) return@withLimit reject("belongs to another network")
            val nonce = newNonce()
            val session = session(hello, self, nonce)
            connection.send(Wire.encode(Welcome(self, network(), nonce, session?.proof("welcome").orEmpty())))
            if (hello.probe) return@withLimit Result.Accepted(hello.peer, hello.network, null, probe = true)
            val confirm = connection.greeting() as? Confirm ?: return@withLimit Result.Failed("no confirmation")
            if (!matches(session?.proof("confirm"), confirm.proof)) return@withLimit reject("wrong cluster key")
            Result.Accepted(hello.peer, hello.network, session?.frames(caller = false), probe = false)
        }

    private suspend fun withLimit(block: suspend () -> Result): Result =
        try {
            withTimeoutOrNull(TIMEOUT_MS) { block() } ?: Result.Failed("no answer")
        } catch (e: MalformedMessage) {
            Result.Failed("malformed greeting: ${e.message}")
        }

    private suspend fun Connection.greeting(): Greeting? = receive()?.let(Wire::decodeGreeting)

    /** A node that has not joined yet may talk to any network. */
    private fun fits(other: String?): Boolean = network().let { it == null || other == null || it == other }

    private fun matches(expected: String?, proof: String): Boolean =
        expected == null || MessageDigest.isEqual(expected.toByteArray(), proof.toByteArray())

    private fun session(hello: Hello, answering: Peer, nonce: String): Session? =
        clusterKey?.let {
            Session(hmac(it.toByteArray(), listOf(hello.nonce, nonce, hello.peer, answering).joinToString("\n")))
        }

    private class Session(private val key: ByteArray) {
        fun proof(step: String): String = hmac(key, step).toHexString()

        fun frames(caller: Boolean) = FrameSeal(key, caller)
    }

    companion object {
        const val TIMEOUT_MS = 3_000L

        private val secureRandom = SecureRandom()

        private fun newNonce(): String = ByteArray(16).also(secureRandom::nextBytes).toHexString()
    }
}

/** Marks the frames of one connection, in order and by direction, so they cannot be forged, changed or replayed. */
class FrameSeal(private val key: ByteArray, private val caller: Boolean) {
    private var sent = 0L
    private var received = 0L

    fun seal(text: String): String = code(caller, sent++, text) + text

    /** Returns the text, or null when the frame does not belong here. */
    fun open(frame: String): String? {
        val text = frame.drop(CODE_LENGTH)
        val expected = code(!caller, received++, text)
        return text.takeIf { MessageDigest.isEqual(expected.toByteArray(), frame.take(CODE_LENGTH).toByteArray()) }
    }

    private fun code(byCaller: Boolean, number: Long, text: String) = hmac(
        key,
        "$byCaller $number\n$text",
    ).toHexString()

    private companion object {
        const val CODE_LENGTH = 64
    }
}

private fun hmac(key: ByteArray, text: String): ByteArray =
    Mac.getInstance("HmacSHA256").run {
        init(SecretKeySpec(key, algorithm))
        doFinal(text.toByteArray())
    }
