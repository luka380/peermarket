package io.github.luka380.peermarket.node.log

import io.github.luka380.peermarket.shared.ItemId
import io.github.luka380.peermarket.shared.Listing
import io.github.luka380.peermarket.shared.NodeId
import io.github.luka380.peermarket.shared.Peer
import kotlin.test.Test
import kotlin.test.assertEquals

class EventLogTest {
    /** The assignment checks these lines with a script, so every character counts. */
    @Test
    fun `lines have the prescribed form`() {
        val lines = ArrayList<String>()
        val log = EventLog()
        val stop = log.listen(lines::add)
        val x = NodeId("X")
        val a = ItemId("A")
        log.neighbours(x, listOf(NodeId("Y"), NodeId("Z")))
        log.weakFail(x)
        log.strongFail(x)
        log.backupTakeover(x, listOf(a, ItemId("B")))
        log.listed(a, "Neki Naziv", 3)
        log.searchResult(Listing(a, "Neki Naziv", 3, 0, Peer(NodeId("W"), "h", 1), "o"))
        log.notification(x, a)
        log.mutexRequest(a)
        log.mutexAcquired()
        log.buySuccess(a, 2, 1)
        log.buyFailed(a, "OUT_OF_STOCK")
        log.mutexReleased()
        stop()
        log.mutexReleased()
        assertEquals(
            """
            [SYS-NEIGHBORS] my_id:X neighbors:Y,Z
            [SYS-WEAK-FAIL] node:X
            [SYS-STRONG-FAIL] node:X
            [SYS-BACKUP-TAKEOVER] node:X item_ids:A,B
            [MARKET-LIST] item_id:A name:"Neki Naziv" qty:3
            [MARKET-SEARCH-RESULT] item_id:A name:"Neki Naziv" qty:3 owner_id:W
            [MARKET-NOTIFICATION] node:X posted item_id:A
            [MUTEX-REQUEST] item_id:A
            [MUTEX-ACQUIRED]
            [MARKET-BUY-SUCCESS] item_id:A qty_bought:2 remaining_qty:1
            [MARKET-BUY-FAIL] item_id:A reason:OUT_OF_STOCK
            [MUTEX-RELEASED]
            """.trimIndent(),
            lines.joinToString("\n"),
        )
    }
}
