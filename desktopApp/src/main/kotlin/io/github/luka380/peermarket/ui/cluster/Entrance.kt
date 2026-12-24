package io.github.luka380.peermarket.ui.cluster

import io.github.luka380.peermarket.shared.NodeId
import io.github.luka380.peermarket.shared.Peer
import io.github.luka380.peermarket.shared.control.ControlAddress

/** The first address the app is told, from which it finds all nodes. */
sealed interface Entrance {
    val host: String
    val port: Int

    /** Where the control connection of [node] can be opened. */
    fun addressOf(node: Peer): ControlAddress

    /** The gateway of a cluster in containers, which passes connections on. */
    data class Gateway(override val host: String, override val port: Int) : Entrance {
        override fun addressOf(node: Peer) = ControlAddress(host, port, "/nodes/${node.id}/control")
    }

    /** The control address of any node, whose neighbours can be reached directly. */
    data class Node(override val host: String, override val port: Int) : Entrance {
        override fun addressOf(node: Peer) = ControlAddress(node.controlHost, node.controlPort)
    }

    companion object {
        /** Returns null unless [text] is of the form host:port. */
        fun parse(text: String, gateway: Boolean): Entrance? {
            val host = text.trim().substringBeforeLast(':', "")
            val port = text.trim().substringAfterLast(':').toIntOrNull()
            return when {
                host.isBlank() || host.any { it.isWhitespace() || it == '/' } || port !in 1..65535 -> null
                gateway -> Gateway(host, port!!)
                else -> Node(host, port!!)
            }
        }
    }
}

/** The short form of an id for places with little room. */
fun NodeId.short(): String = if (value.length <= 12) value else value.substringBeforeLast('-').take(12)
