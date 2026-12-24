package io.github.luka380.peermarket.node.log

import io.github.luka380.peermarket.shared.id.ItemId
import io.github.luka380.peermarket.shared.id.NodeId
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals

class MarketLoggerTest {

    private val captured = mutableListOf<String>()

    @BeforeTest fun install() {
        MarketLogger.sink = { captured.add(it) }
    }

    @AfterTest fun restore() {
        MarketLogger.sink = ::println
        captured.clear()
    }

    @Test fun `neighbors line format is exact`() {
        MarketLogger.neighbors(NodeId("A"), listOf(NodeId("B"), NodeId("C")))
        assertEquals("[SYS-NEIGHBORS] my_id:A neighbors:B,C", captured.single())
    }

    @Test fun `market list quotes the name`() {
        MarketLogger.marketList(ItemId("X"), "Brz Telefon", 3)
        assertEquals("[MARKET-LIST] item_id:X name:\"Brz Telefon\" qty:3", captured.single())
    }

    @Test fun `search result line format is exact`() {
        MarketLogger.searchResult(ItemId("X"), "Brz Telefon", 3, NodeId("W"))
        assertEquals("[MARKET-SEARCH-RESULT] item_id:X name:\"Brz Telefon\" qty:3 owner_id:W", captured.single())
    }

    @Test fun `mutex lifecycle lines are bare and ordered`() {
        MarketLogger.mutexRequest(ItemId("X"))
        MarketLogger.mutexAcquired()
        MarketLogger.buySuccess(ItemId("X"), bought = 2, remaining = 1)
        MarketLogger.mutexReleased()
        assertEquals(
            listOf(
                "[MUTEX-REQUEST] item_id:X",
                "[MUTEX-ACQUIRED]",
                "[MARKET-BUY-SUCCESS] item_id:X qty_bought:2 remaining_qty:1",
                "[MUTEX-RELEASED]",
            ),
            captured,
        )
    }

    @Test fun `buy fail line uses OUT_OF_STOCK reason`() {
        MarketLogger.buyFailOutOfStock(ItemId("X"))
        assertEquals("[MARKET-BUY-FAIL] item_id:X reason:OUT_OF_STOCK", captured.single())
    }

    @Test fun `weak strong fail and takeover formats`() {
        MarketLogger.weakFail(NodeId("X"))
        MarketLogger.strongFail(NodeId("X"))
        MarketLogger.backupTakeover(NodeId("X"), listOf(ItemId("A"), ItemId("B")))
        assertEquals(
            listOf(
                "[SYS-WEAK-FAIL] node:X",
                "[SYS-STRONG-FAIL] node:X",
                "[SYS-BACKUP-TAKEOVER] node:X item_ids:A,B",
            ),
            captured,
        )
    }
}
