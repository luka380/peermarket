package io.github.luka380.peermarket.node.sim

import io.github.luka380.peermarket.node.sim.PurchaseRecord.Answer
import io.github.luka380.peermarket.shared.NodeId
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** A judge that approves of everything would make the random test worthless. */
class SimpleMarketTest {
    private fun purchase(from: Long, to: Long, quantity: Int, answer: Answer) =
        PurchaseRecord(NodeId("n$from"), "bike", quantity, from, from, to, to, answer)

    private fun explains(stock: Int, left: Int, vararg purchases: PurchaseRecord) =
        SimpleMarket.explains(stock, purchases.toList(), left)

    private fun bought(left: Int) = Answer.Bought(left)

    @Test
    fun `right histories are accepted, in whatever order the purchases took effect`() {
        assertTrue(explains(5, 1, purchase(1, 9, 2, bought(1)), purchase(2, 8, 2, bought(3))))
        assertTrue(explains(3, 1, purchase(1, 2, 2, bought(1)), purchase(3, 4, 2, Answer.OutOfStock)))
        assertTrue(explains(3, 3, purchase(1, 2, 2, Answer.NothingBought)))
    }

    @Test
    fun `an open purchase may have happened or not`() {
        assertTrue(explains(3, 1, purchase(1, 2, 2, Answer.Open)))
        assertTrue(explains(3, 3, purchase(1, 2, 2, Answer.Open)))
        assertFalse(explains(3, 2, purchase(1, 2, 2, Answer.Open)))
    }

    @Test
    fun `mistakes are found`() {
        assertFalse(explains(2, 0, purchase(1, 9, 2, bought(0)), purchase(2, 8, 2, bought(0))), "sold twice")
        assertFalse(explains(5, 5, purchase(1, 2, 2, bought(3))), "a lost sale")
        assertFalse(explains(5, 3, purchase(1, 2, 2, Answer.NothingBought)), "sold although it was denied")
        assertFalse(
            explains(5, 3, purchase(1, 2, 2, bought(3)), purchase(3, 4, 2, Answer.OutOfStock)),
            "denied for no reason",
        )
        assertFalse(explains(5, 1, purchase(1, 2, 2, bought(1)), purchase(3, 4, 2, bought(3))), "the past was changed")
        assertFalse(explains(1, -1, purchase(1, 2, 2, bought(-1))), "negative stock")
    }
}
