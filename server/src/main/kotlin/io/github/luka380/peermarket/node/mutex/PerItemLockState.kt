package io.github.luka380.peermarket.node.mutex

import io.github.luka380.peermarket.shared.id.NodeId
import java.util.PriorityQueue

class PerItemLockState {
    data class Pending(val buyerId: NodeId, val requestTs: Long, val requestedQty: Int)

    var heldBy: NodeId? = null
        private set
    private val queue: PriorityQueue<Pending> =
        PriorityQueue(compareBy({ it.requestTs }, { it.buyerId.value }))

    @Synchronized
    fun tryGrantOrEnqueue(req: Pending): Boolean {
        if (heldBy == null) {
            heldBy = req.buyerId
            return true
        }
        queue.add(req)
        return false
    }

    @Synchronized
    fun releaseAndNext(buyerId: NodeId): Pending? {
        check(heldBy == buyerId) { "release called by $buyerId but lock held by $heldBy" }
        heldBy = null
        val nxt = queue.poll() ?: return null
        heldBy = nxt.buyerId
        return nxt
    }
}
