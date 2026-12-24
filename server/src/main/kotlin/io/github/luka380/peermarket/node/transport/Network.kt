package io.github.luka380.peermarket.node.transport

/** A way to open connections: WebSockets in a real node, simulated ones in tests. */
fun interface Network {
    /** Returns null when nobody answers there. */
    suspend fun connect(host: String, port: Int): Connection?
}

/** Carries texts between two nodes. Only the handshake relies on their order, and nothing on their arrival. */
interface Connection {
    suspend fun send(text: String)

    /** The next text, or null when the connection has ended. */
    suspend fun receive(): String?

    fun close()
}
