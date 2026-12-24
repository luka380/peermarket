package io.github.luka380.peermarket.shared.protocol

import io.github.luka380.peermarket.shared.ItemId
import io.github.luka380.peermarket.shared.Limits
import io.github.luka380.peermarket.shared.NodeId
import io.github.luka380.peermarket.shared.Peer
import io.github.luka380.peermarket.shared.ShardGroup
import io.github.luka380.peermarket.shared.Shards

/** Messages that can be parsed may still contain nonsense. Only what passes this check reaches the rest of a node. */
fun Message.isSensible(): Boolean =
    when (this) {
        is Exchange -> known.all { it.isSensible() } && epochs.size == Shards.COUNT

        is ExchangeReply -> {
            (known + successors).all { it.isSensible() } &&
                predecessor?.isSensible() != false &&
                groups.all { it.isSensible() } &&
                epochs.size == Shards.COUNT
        }

        is Found -> nodes.all { it.isSensible() }
        is WitnessRequest -> suspect.isSensible()
        is Groups -> groups.all { it.isSensible() }
        is Prepare -> item.isSensible(shard)
        is Promise -> accepted?.isSensible() != false
        is Accept -> value.isSensible(shard)
        is Refused -> group?.isSensible() != false
        is GroupPrepare -> isShard(shard)
        is GroupPromise -> group?.isSensible() != false
        is GroupAccept -> next.isSensible()
        is Seal -> next.isSensible() && next.epoch == epoch + 1
        is Install -> state.isSensible()
        is StateRequest -> isShard(shard)
        is ShardState -> group.isSensible() && listings.all { it.isSensible(group.shard) } &&
            waiting.values.all { waiters -> waiters.all { it.silentMs >= 0 } }
        is Sync -> digests.keys.all(::isShard)
        is SyncReply -> versions.keys.all(::isShard)
        is Repair -> isShard(shard) && listings.all { it.isSensible(shard) }
        is LockAnnounce -> item.isSensible(shard) && ticket.buyer.isSensible()
        is LockLeave -> item.isSensible(shard)
        is LockRequest -> Limits.isIdentifier(item.value) && ticket.buyer.isSensible()
        is LockReply -> Limits.isIdentifier(item.value)
        is Search -> Limits.isName(text)
        is SearchReply -> epochs.keys.all(::isShard) && matches.all { it.isSensible() }
        is SubscribeReply -> missed.all { Limits.isIdentifier(it.item.value) }
        is Notify -> Limits.isIdentifier(publication.item.value)
        is HandOver -> owner.isSensible() && items.size <= MAX_HANDED_OVER_AT_ONCE &&
            items.all { Limits.isIdentifier(it.value) }
        is HandedOver -> items.all { Limits.isIdentifier(it.value) }
        is Ok, is Ping, is Pong, is Find, is WitnessReply, is Bye, is RenewContact, is CanHold, is LockWaiting,
        is Subscribe,
        -> true
    }

fun Peer.isSensible(): Boolean =
    id.isSensible() && isHost(host) && port in 1..65535 && isHost(controlHost) && controlPort in 0..65535

private fun NodeId.isSensible() = Limits.isIdentifier(value)

private fun ItemId.isSensible(shard: Int) = Limits.isIdentifier(value) && Shards.of(this) == shard

private fun StoredListing.isSensible(shard: Int = Shards.of(listing.id)) =
    listing.isValid() && listing.id.isSensible(shard) && listing.owner.isSensible()

private fun ShardGroup.isSensible() =
    isShard(shard) && epoch > 0 && members.isNotEmpty() && members.size <= MAX_MEMBERS &&
        members.all { it.isSensible() } && members.distinctBy { it.id }.size == members.size

private fun isShard(shard: Int) = shard in 0 until Shards.COUNT

private fun isHost(host: String) =
    host.length in 1..253 && host.none { it.isWhitespace() || it.isISOControl() || it in "/\"@?#" }

private const val MAX_MEMBERS = 9

private const val MAX_HANDED_OVER_AT_ONCE = 100
