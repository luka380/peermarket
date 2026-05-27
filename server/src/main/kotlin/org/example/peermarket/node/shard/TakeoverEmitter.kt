package org.example.peermarket.node.shard

import org.example.peermarket.node.log.MarketLogger
import org.example.peermarket.shared.id.NodeId
import org.example.peermarket.shared.shard.shardOf

/**
 * Emits [SYS-BACKUP-TAKEOVER] if self has been promoted to primary of any
 * shard where the dead node was previously the owner of items this node
 * holds. Items "inherited" = items in this node's [ItemStore] whose ownerId
 * equals [dead] AND whose shard's new primary is [selfId].
 */
class TakeoverEmitter(
    private val selfId: NodeId,
    private val store: ItemStore,
) {
    fun emit(prev: ShardMembership, next: ShardMembership, dead: NodeId) {
        val inherited = store.snapshot()
            .filter { it.ownerId == dead }
            .filter { next.primaryOf(shardOf(it.id)) == selfId }
            .map { it.id }
        if (inherited.isNotEmpty()) {
            MarketLogger.backupTakeover(dead, inherited)
        }
    }
}
