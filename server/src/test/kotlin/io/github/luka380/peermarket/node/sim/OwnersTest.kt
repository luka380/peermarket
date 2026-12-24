package io.github.luka380.peermarket.node.sim

import io.github.luka380.peermarket.shared.Ballot
import io.github.luka380.peermarket.shared.ItemId
import io.github.luka380.peermarket.shared.Listing
import io.github.luka380.peermarket.shared.NodeId
import io.github.luka380.peermarket.shared.Peer
import io.github.luka380.peermarket.shared.protocol.StoredListing
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** This judge must not approve of everything either. */
class OwnersTest {
    private val owners = Owners()
    private var round = 0L

    private fun write(writer: String, owner: String) {
        val listing = Listing(ItemId("bike"), "bike", 1, 0, Peer(NodeId(owner), "sim", 1), "origin")
        owners.onWrite(StoredListing(Ballot(1, ++round, NodeId(writer)), listing))
    }

    private fun taken(previous: String) = "[SYS-BACKUP-TAKEOVER] node:$previous item_ids:car,bike"

    @Test
    fun `an owner that got a listing back can lose it again, even if it died before it could say so`() {
        write("a", "a")
        write("b", "b")
        write("a", "a")
        write("c", "c")
        assertNull(owners.mistake(listOf(taken("a"), taken("a").replace("car,", ""))))
    }

    @Test
    fun `an announcement without a new owner is a mistake`() {
        write("a", "a")
        write("b", "b")
        // A buyer that has not heard of the change yet does not make the old owner the owner again.
        write("buyer", "a")
        write("b", "b")
        assertNull(owners.mistake(listOf(taken("a"))))
        val twice = taken("a").replace("car,", "")
        assertEquals("bike was taken over from a 2 times", owners.mistake(listOf(twice, twice)))
    }
}
