package org.example.peermarket.node.discovery

import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.ConcurrentHashMap
import kotlin.concurrent.thread

data class BootstrapContact(val nodeId: String, val host: String, val port: Int)

class BootstrapServer(private val listenPort: Int) {

    private val contacts: MutableMap<String, BootstrapContact> = ConcurrentHashMap()
    @Volatile private var server: ServerSocket? = null

    fun start() {
        val s = ServerSocket(listenPort)
        server = s
        thread(isDaemon = true, name = "bootstrap-accept") {
            while (!s.isClosed) {
                val sock = try { s.accept() } catch (_: Exception) { return@thread }
                thread(isDaemon = true) { handle(sock) }
            }
        }
    }

    fun stop() { server?.close() }

    private fun handle(sock: Socket) = sock.use {
        val reader = it.getInputStream().bufferedReader()
        val writer = it.getOutputStream().bufferedWriter()

        val line = reader.readLine() ?: return@use
        when {
            line.contains("\"register\"") -> {
                val (id, host, port) = parseRegister(line)
                contacts[id] = BootstrapContact(id, host, port)
                writer.write("""{"ok":true}""" + "\n"); writer.flush()
            }
            line.contains("\"request\"") -> {
                val pick = contacts.values.randomOrNull()
                writer.write(
                    if (pick == null) """{"ok":false,"reason":"no_peers"}""" + "\n"
                    else """{"ok":true,"host":"${pick.host}","port":${pick.port},"nodeId":"${pick.nodeId}"}""" + "\n",
                )
                writer.flush()
            }
        }
    }

    private fun parseRegister(line: String): Triple<String, String, Int> {
        val id   = Regex("\"nodeId\"\\s*:\\s*\"([^\"]+)\"").find(line)!!.groupValues[1]
        val host = Regex("\"host\"\\s*:\\s*\"([^\"]+)\"").find(line)!!.groupValues[1]
        val port = Regex("\"port\"\\s*:\\s*(\\d+)").find(line)!!.groupValues[1].toInt()
        return Triple(id, host, port)
    }

    fun seedForTest(contact: BootstrapContact) { contacts[contact.nodeId] = contact }
}
