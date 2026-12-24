package io.github.luka380.peermarket.node.shard

import java.util.concurrent.atomic.AtomicReference

/**
 * Lock-free read, CAS-loop merge. Snapshots are immutable; the only
 * mutating operation is [merge], which compares the incoming snapshot
 * to the current one using [ShardMembership.moreRecent].
 */
class ShardMembershipStore(initial: ShardMembership = ShardMembership.EMPTY) {

    private val ref = AtomicReference(initial)

    fun snapshot(): ShardMembership = ref.get()

    fun merge(incoming: ShardMembership): ShardMembership {
        while (true) {
            val cur = ref.get()
            val winner = ShardMembership.moreRecent(cur, incoming)
            if (winner === cur) return cur
            if (ref.compareAndSet(cur, winner)) return winner
        }
    }
}
