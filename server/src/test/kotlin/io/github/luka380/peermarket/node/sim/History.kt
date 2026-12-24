package io.github.luka380.peermarket.node.sim

import io.github.luka380.peermarket.shared.NodeId

/** What a buyer was told about one purchase, taken from the lines its node has printed. */
data class PurchaseRecord(
    val buyer: NodeId,
    val item: String,
    val quantity: Int,
    val requested: Long,
    val acquired: Long?,
    val answered: Long?,
    val released: Long?,
    val answer: Answer,
) {
    sealed interface Answer {
        data class Bought(val remaining: Int) : Answer

        data object OutOfStock : Answer

        /** The node promised that nothing was bought. */
        data object NothingBought : Answer

        /** The node never said how it ended, or said that it does not know. */
        data object Open : Answer
    }
}

/** Reads the purchases out of the printed lines and checks the order in which the lines have to appear. */
object History {
    private val request = Regex("""\[MUTEX-REQUEST] item_id:(\S+)""")
    private val success = Regex("""\[MARKET-BUY-SUCCESS] item_id:(\S+) qty_bought:(\d+) remaining_qty:(-?\d+)""")
    private val failure = Regex("""\[MARKET-BUY-FAIL] item_id:(\S+) reason:(\S+)""")

    /** [quantities] are the quantities of the purchases of every node, in the order in which they were started. */
    fun purchases(lines: List<Line>, quantities: Map<NodeId, List<Int>>): List<PurchaseRecord> =
        lines.groupBy { it.node }.flatMap { (node, printed) -> purchasesOf(node, printed, quantities[node].orEmpty()) }

    private fun purchasesOf(node: NodeId, lines: List<Line>, quantities: List<Int>): List<PurchaseRecord> {
        val records = ArrayList<PurchaseRecord>()
        var open: PurchaseRecord? = null
        for ((time, _, text) in lines) {
            val current = open
            when (text.substringBefore(']') + "]") {
                "[MUTEX-REQUEST]" -> {
                    check(current == null) { "$node starts a purchase during another one" }
                    val item = request.matchEntire(text)!!.groupValues[1]
                    open =
                        PurchaseRecord(
                            node,
                            item,
                            quantities[records.size],
                            time,
                            null,
                            null,
                            null,
                            PurchaseRecord.Answer.Open,
                        )
                }

                "[MUTEX-ACQUIRED]" -> open = current!!.also { check(it.acquired == null) }.copy(acquired = time)

                "[MARKET-BUY-SUCCESS]" -> {
                    val (item, quantity, remaining) = success.matchEntire(text)!!.destructured
                    check(current?.acquired != null && current.answered == null && current.item == item) {
                        "$node: $text"
                    }
                    check(quantity.toInt() == current.quantity)
                    open = current.copy(answered = time, answer = PurchaseRecord.Answer.Bought(remaining.toInt()))
                }

                "[MARKET-BUY-FAIL]" -> {
                    val (item, reason) = failure.matchEntire(text)!!.destructured
                    check(current?.acquired != null && current.answered == null && current.item == item) {
                        "$node: $text"
                    }
                    val answer =
                        if (reason ==
                            "OUT_OF_STOCK"
                        ) {
                            PurchaseRecord.Answer.OutOfStock
                        } else {
                            PurchaseRecord.Answer.NothingBought
                        }
                    open = current.copy(answered = time, answer = answer)
                }

                "[MUTEX-RELEASED]" -> {
                    check(current?.answered != null) { "$node releases without an answer" }
                    records += current.copy(released = time)
                    open = null
                }

                "[MUTEX-ABANDONED]" -> {
                    check(current != null && current.acquired == null)
                    records += current.copy(answered = time, answer = PurchaseRecord.Answer.NothingBought)
                    open = null
                }
            }
        }
        return records + listOfNotNull(open)
    }
}

/**
 * The simplest possible market: one number per listing. It looks for an order of all purchases that respects when they
 * began and ended, and in which every single answer is right. If there is none, the cluster has sold something twice,
 * lost a sale, or given a wrong answer.
 */
object SimpleMarket {
    fun explains(stock: Int, purchases: List<PurchaseRecord>, finalStock: Int): Boolean {
        val relevant = purchases.filter { it.answer != PurchaseRecord.Answer.NothingBought }.sortedBy { it.requested }
        return Search(relevant, finalStock).run(0, stock)
    }

    private class Search(private val purchases: List<PurchaseRecord>, private val finalStock: Int) {
        private val dead = HashSet<Pair<java.util.BitSet, Int>>()
        private val done = java.util.BitSet()

        fun run(depth: Int, stock: Int): Boolean {
            val open = purchases.indices.filter { !done[it] }
            val certain = open.filter { purchases[it].answer != PurchaseRecord.Answer.Open }
            if (certain.isEmpty() && stock == finalStock) return true
            if (!dead.add(done.clone() as java.util.BitSet to stock)) return false
            // Whatever comes next must have begun before the first of the remaining ones was answered.
            val limit = certain.minOfOrNull { purchases[it].answered!! } ?: Long.MAX_VALUE
            for (i in open) {
                if (purchases[i].requested > limit) break
                val next = apply(purchases[i], stock) ?: continue
                done.set(i)
                if (run(depth + 1, next)) return true
                done.clear(i)
            }
            return false
        }

        private fun apply(purchase: PurchaseRecord, stock: Int): Int? =
            when (val answer = purchase.answer) {
                is PurchaseRecord.Answer.Bought -> {
                    answer.remaining.takeIf { stock - purchase.quantity == it && it >= 0 }
                }

                PurchaseRecord.Answer.OutOfStock -> stock.takeIf { it < purchase.quantity }
                PurchaseRecord.Answer.Open -> (stock - purchase.quantity).takeIf { it >= 0 }
                PurchaseRecord.Answer.NothingBought -> null
            }
    }
}
