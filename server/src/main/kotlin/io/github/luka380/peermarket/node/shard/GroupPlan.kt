package io.github.luka380.peermarket.node.shard

import io.github.luka380.peermarket.shared.NodeId
import io.github.luka380.peermarket.shared.Peer

/** Decides who should be in the next group of a shard. */
object GroupPlan {
    /**
     * Moves from [current] towards [target], the nodes that should hold the shard according to the ring. Returns null
     * if there is nothing to do.
     *
     * One step replaces only so many members that those who stay are a majority of the next group. The group can then
     * go on working even if all newcomers die at once.
     */
    fun next(current: List<Peer>, target: List<Peer>, replicas: Int, gone: (NodeId) -> Boolean): List<Peer>? {
        val alive = current.filterNot { gone(it.id) }
        val wanted = target.filterNot { gone(it.id) }.take(replicas)
        val newcomers = wanted.filter { it.id !in current.ids() }
        val size = wanted.size.coerceAtLeast(alive.size.coerceAtMost(replicas))
        val stayers = alive.sortedBy { peer ->
            wanted.indexOfFirst { it.id == peer.id }.let {
                if (it <
                    0
                ) {
                    size
                } else {
                    it
                }
            }
        }

        for (added in minOf(newcomers.size, size) downTo 0) {
            val stay = stayers.take(size - added)
            // A single member cannot remain a majority of a larger group, so there this rule cannot be kept.
            val safe = added < stay.size || current.size == 1 || (added == 0 && stay.isNotEmpty())
            if (!safe || (current.size == 1 && added > 2)) continue
            val next = stay + newcomers.take(added)
            return next.takeIf { it.isNotEmpty() && it.ids() != current.ids() }
        }
        return null
    }

    /**
     * Whether a smaller group would survive more further deaths than [current], of which some members are gone.
     *
     * Four members need three votes, just like five. So leaving out one dead member of five gains nothing, and if that
     * member was only cut off, it loses the vote that may be needed after the next deaths.
     */
    fun isShrinkingUseful(current: List<Peer>, next: List<Peer>, gone: (NodeId) -> Boolean): Boolean {
        val alive = current.count { !gone(it.id) }
        return spareVotes(next.size, next.size) > spareVotes(alive, current.size)
    }

    private fun spareVotes(alive: Int, size: Int) = alive - (size / 2 + 1)

    private fun List<Peer>.ids(): Set<NodeId> = map { it.id }.toSet()
}
