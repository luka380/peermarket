package org.example.peermarket.node.discovery

import java.net.InetSocketAddress
import java.net.Socket
import kotlin.time.Duration.Companion.seconds

class BootstrapClient(private val host: String, private val port: Int) {

    /** Register self with the bootstrap server, then close. Idempotent. */
    fun register(selfNodeId: String, selfHost: String, selfPort: Int) {
        Socket().use { sock ->
            sock.connect(InetSocketAddress(host, port), 3.seconds.inWholeMilliseconds.toInt())
            sock.getOutputStream().bufferedWriter().also { w ->
                w.write("""{"register":{"nodeId":"$selfNodeId","host":"$selfHost","port":$selfPort}}""" + "\n")
                w.flush()
            }
            // We don't care about the response — the design requires the conversation
            // to terminate after one hand-off.
        }
    }

    /** Ask the bootstrap server for ONE contact. Closes the socket on return. */
    fun requestOneContact(): BootstrapContact? {
        Socket().use { sock ->
            sock.connect(InetSocketAddress(host, port), 3.seconds.inWholeMilliseconds.toInt())
            sock.getOutputStream().bufferedWriter().also {
                it.write("""{"request":true}""" + "\n"); it.flush()
            }
            val resp = sock.getInputStream().bufferedReader().readLine() ?: return null
            if (!resp.contains("\"ok\":true")) return null
            val id   = Regex("\"nodeId\"\\s*:\\s*\"([^\"]+)\"").find(resp)!!.groupValues[1]
            val h    = Regex("\"host\"\\s*:\\s*\"([^\"]+)\"").find(resp)!!.groupValues[1]
            val p    = Regex("\"port\"\\s*:\\s*(\\d+)").find(resp)!!.groupValues[1].toInt()
            return BootstrapContact(id, h, p)
        }
    }
}
