package io.github.luka380.peermarket.node.discovery

import java.net.InetSocketAddress
import java.net.Socket
import kotlin.time.Duration.Companion.seconds

class BootstrapClient(private val host: String, private val port: Int) {

    /** Register self with the bootstrap server, then close. Idempotent. */
    fun register(selfNodeId: String, selfHost: String, selfPort: Int, selfControlPort: Int = 0) {
        Socket().use { sock ->
            sock.connect(InetSocketAddress(host, port), 3.seconds.inWholeMilliseconds.toInt())
            sock.getOutputStream().bufferedWriter().also { w ->
                w.write(
                    """{"register":{"nodeId":"$selfNodeId","host":"$selfHost","port":$selfPort,"controlPort":$selfControlPort}}""" + "\n"
                )
                w.flush()
            }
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
            val cp   = Regex("\"controlPort\"\\s*:\\s*(\\d+)").find(resp)?.groupValues?.get(1)?.toIntOrNull() ?: 0
            return BootstrapContact(id, h, p, cp)
        }
    }

    /** Ask the bootstrap server for ALL known contacts. Used by the GUI. */
    fun requestAllContacts(): List<BootstrapContact> {
        Socket().use { sock ->
            sock.connect(InetSocketAddress(host, port), 3.seconds.inWholeMilliseconds.toInt())
            sock.getOutputStream().bufferedWriter().also {
                it.write("""{"list_all":true}""" + "\n"); it.flush()
            }
            val resp = sock.getInputStream().bufferedReader().readLine() ?: return emptyList()
            if (!resp.contains("\"ok\":true")) return emptyList()
            val arrayBody = Regex("\"contacts\"\\s*:\\s*\\[(.*)\\]").find(resp)?.groupValues?.get(1) ?: return emptyList()
            return Regex("\\{[^}]*}").findAll(arrayBody).mapNotNull { m ->
                val item = m.value
                val id   = Regex("\"nodeId\"\\s*:\\s*\"([^\"]+)\"").find(item)?.groupValues?.get(1) ?: return@mapNotNull null
                val h    = Regex("\"host\"\\s*:\\s*\"([^\"]+)\"").find(item)?.groupValues?.get(1) ?: return@mapNotNull null
                val p    = Regex("\"port\"\\s*:\\s*(\\d+)").find(item)?.groupValues?.get(1)?.toIntOrNull() ?: return@mapNotNull null
                val cp   = Regex("\"controlPort\"\\s*:\\s*(\\d+)").find(item)?.groupValues?.get(1)?.toIntOrNull() ?: 0
                BootstrapContact(id, h, p, cp)
            }.toList()
        }
    }
}
