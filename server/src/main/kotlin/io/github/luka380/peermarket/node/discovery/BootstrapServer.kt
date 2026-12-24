package io.github.luka380.peermarket.node.discovery

import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.ConcurrentHashMap
import kotlin.concurrent.thread

data class BootstrapContact(
    val nodeId: String,
    val host: String,
    val port: Int,
    val controlPort: Int = 0,
)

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
                val parsed = parseRegister(line)
                contacts[parsed.nodeId] = parsed
                writer.write("""{"ok":true}""" + "\n"); writer.flush()
            }
            // Full contact list — used by the GUI for discovery.
            line.contains("\"list_all\"") -> {
                val items = contacts.values.joinToString(",") {
                    """{"nodeId":"${it.nodeId}","host":"${it.host}","port":${it.port},"controlPort":${it.controlPort}}"""
                }
                writer.write("""{"ok":true,"contacts":[$items]}""" + "\n"); writer.flush()
            }
            line.contains("\"request\"") -> {
                val pick = contacts.values.randomOrNull()
                writer.write(
                    if (pick == null) """{"ok":false,"reason":"no_peers"}""" + "\n"
                    else """{"ok":true,"host":"${pick.host}","port":${pick.port},"nodeId":"${pick.nodeId}","controlPort":${pick.controlPort}}""" + "\n",
                )
                writer.flush()
            }
        }
    }

    private fun parseRegister(line: String): BootstrapContact {
        val id   = Regex("\"nodeId\"\\s*:\\s*\"([^\"]+)\"").find(line)!!.groupValues[1]
        val host = Regex("\"host\"\\s*:\\s*\"([^\"]+)\"").find(line)!!.groupValues[1]
        val port = Regex("\"port\"\\s*:\\s*(\\d+)").find(line)!!.groupValues[1].toInt()
        val cp   = Regex("\"controlPort\"\\s*:\\s*(\\d+)").find(line)?.groupValues?.get(1)?.toIntOrNull() ?: 0
        return BootstrapContact(id, host, port, cp)
    }

    fun seedForTest(contact: BootstrapContact) { contacts[contact.nodeId] = contact }
}
