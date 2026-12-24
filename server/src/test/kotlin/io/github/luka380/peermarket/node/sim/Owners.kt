package io.github.luka380.peermarket.node.sim

import io.github.luka380.peermarket.shared.Ballot
import io.github.luka380.peermarket.shared.NodeId
import io.github.luka380.peermarket.shared.protocol.Accept
import io.github.luka380.peermarket.shared.protocol.StoredListing
import io.github.luka380.peermarket.shared.protocol.Wire
import java.util.TreeMap

/**
 * Judges the announcements of takeovers. Whoever takes over a listing says so once, and only an owner that got it back
 * can lose it a second time. Whether it got it back is taken from what it wrote to the replicas, because it may have died
 * before it could say so.
 */
class Owners {
    private val written = HashMap<String, TreeMap<Ballot, NodeId>>()

    fun onSend(text: String) {
        if (""""type":"ACCEPT"""" in text) (Wire.decodeEnvelope(text).message as? Accept)?.let { onWrite(it.value) }
    }

    fun onWrite(value: StoredListing) {
        written.getOrPut(value.listing.id.value) { TreeMap() }[value.ballot] = value.listing.owner.id
    }

    /** What is wrong with these lines, or null. */
    fun mistake(lines: List<String>): String? {
        val taken =
            lines.filter { it.startsWith("[SYS-BACKUP-TAKEOVER]") }.flatMap { line ->
                val previous = NodeId(line.substringAfter("node:").substringBefore(' '))
                line.substringAfter("item_ids:").split(',').map { it to previous }
            }
        return taken.groupingBy { it }.eachCount().entries.firstNotNullOfOrNull { (change, times) ->
            val (item, previous) = change
            "$item was taken over from $previous $times times".takeIf { times > 1 + regained(item, previous) }
        }
    }

    /** How often [node] itself has replaced another owner. */
    private fun regained(item: String, node: NodeId): Int =
        written[item].orEmpty().entries.zipWithNext().count { (before, after) ->
            before.value != node && after.value == node && after.key.node == node
        }
}
