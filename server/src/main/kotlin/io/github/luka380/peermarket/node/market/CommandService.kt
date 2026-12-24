package io.github.luka380.peermarket.node.market

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.serialization.json.Json
import io.github.luka380.peermarket.node.log.MarketLogger
import io.github.luka380.peermarket.node.shard.ItemStore
import io.github.luka380.peermarket.node.shard.Replication
import io.github.luka380.peermarket.node.shard.ShardMembershipStore
import io.github.luka380.peermarket.shared.id.ItemId
import io.github.luka380.peermarket.shared.id.NodeId
import io.github.luka380.peermarket.shared.id.UuidV7
import io.github.luka380.peermarket.shared.proto.Envelope
import io.github.luka380.peermarket.shared.proto.ListItemAckBody
import io.github.luka380.peermarket.shared.proto.MarketFrameType
import io.github.luka380.peermarket.shared.proto.SearchResultBody
import io.github.luka380.peermarket.shared.proto.ShardFrameType
import io.github.luka380.peermarket.shared.time.LamportClock

/**
 * Dispatch facade for the user-facing market commands. The CLI loop and the
 * GUI control endpoint both call into this class.
 *
 * Inbound market envelopes (SEARCH_QUERY / SEARCH_RESULT / SUB_REGISTER / SUB_NOTIFY)
 * are routed via [handleInbound]. Outbound originator paths are exposed as
 * suspend functions on this class.
 *
 * LIST_ITEM_ACK delivery: the originator registers a pending entry keyed by
 * msgId before sending; this class completes it on receipt.
 */
class CommandService(
    val selfId: NodeId,
    val selfHost: String,
    val selfPort: Int,
    private val membership: ShardMembershipStore,
    private val store: ItemStore,
    private val outbound: Replication.Outbound,
    private val clock: LamportClock,
    private val subs: SubscriptionStore = SubscriptionStore(),
    private val onStop: suspend () -> Nothing,
    private val scope: CoroutineScope =
        CoroutineScope(Dispatchers.Default + SupervisorJob()),
    /** Live finger-table neighbors — enables multi-hop SEARCH_QUERY flood. */
    private val neighborsOf: () -> List<NodeId> = { emptyList() },
) {
    val listItemPending: OriginatorPending<ListItemAckBody> = OriginatorPending()
    val listItemOriginator = ListItemOriginator(selfId, membership, outbound, clock, listItemPending)

    val searchScatter = SearchScatter(
        selfId = selfId,
        membership = membership,
        outbound = outbound,
        selfHost = selfHost,
        selfPort = selfPort,
        neighborsOf = neighborsOf,
    )
    val searchGather = SearchGather()
    val searchResponder = SearchResponder(selfId, store, outbound, neighborsOf)

    val notifier = Notifier(selfId, outbound, subs, clock)
    val subscribeOriginator = SubscribeOriginator(selfId, outbound, clock, selfHost, selfPort)
    val subscribeResponder = SubscribeResponder(subs)

    val lockResponder = io.github.luka380.peermarket.node.mutex.LockResponder(selfId, store, outbound)
    val buyOriginator = io.github.luka380.peermarket.node.mutex.BuyOriginator(selfId, membership, outbound, clock)

    suspend fun listItem(name: String, qty: Int, itemId: String? = null): ListItemAckBody {
        val ack = listItemOriginator.publish(name, qty, itemId)
        if (ack.accepted) {
            scope.launch { notifier.notifyListed(ItemId(ack.itemId)) }
        }
        return ack
    }

    suspend fun search(name: String) {
        val ts = clock.tick()
        val msgId = UuidV7.newString()
        searchGather.open(msgId)
        // Seed the gather with our OWN local matches — the broadcast skips self.
        val localMatches = store.snapshot()
            .filter { it.name.contains(name, ignoreCase = true) }
            .map {
                io.github.luka380.peermarket.shared.proto.SearchResultItem(
                    itemId = it.id.value, name = it.name, qty = it.qty,
                    ownerId = it.ownerId.value, epoch = it.epoch, lamport = it.lamport,
                )
            }
        if (localMatches.isNotEmpty()) {
            searchGather.add(
                msgId,
                io.github.luka380.peermarket.shared.proto.SearchResultBody(localMatches),
            )
        }
        searchScatter.scatter(name, msgId, lamport = ts, epoch = membership.snapshot().epoch)
        // Flush asynchronously — emits [MARKET-SEARCH-RESULT] lines after a short window.
        scope.launch { searchGather.flush(msgId) }
    }

    suspend fun subscribe(targetNodeId: NodeId) {
        subscribeOriginator.subscribe(targetNodeId)
    }

    suspend fun buy(itemId: io.github.luka380.peermarket.shared.id.ItemId, qty: Int):
        io.github.luka380.peermarket.node.mutex.BuyOutcome =
            buyOriginator.buy(itemId, qty)

    suspend fun stop() { onStop() }

    /** Returns true if the envelope was consumed. */
    fun handleInbound(envelope: Envelope, from: NodeId): Boolean {
        when (envelope.type) {
            ShardFrameType.LIST_ITEM_ACK -> {
                val body = Json.decodeFromJsonElement(
                    ListItemAckBody.serializer(),
                    envelope.body,
                )
                listItemPending.complete(envelope.msgId, body)
                return true
            }
            MarketFrameType.SEARCH_QUERY -> {
                scope.launch { searchResponder.handle(envelope, from) }
                return true
            }
            MarketFrameType.SEARCH_RESULT -> {
                val body = Json.decodeFromJsonElement(SearchResultBody.serializer(), envelope.body)
                searchGather.add(envelope.msgId, body)
                return true
            }
            MarketFrameType.SUB_REGISTER -> {
                subscribeResponder.handleRegister(envelope)
                return true
            }
            MarketFrameType.SUB_NOTIFY -> {
                subscribeResponder.handleNotify(envelope)
                return true
            }
            io.github.luka380.peermarket.shared.proto.MutexFrameType.LOCK_REQUEST -> {
                scope.launch { lockResponder.handleLockRequest(envelope, from) }
                return true
            }
            io.github.luka380.peermarket.shared.proto.MutexFrameType.BUY_COMMIT -> {
                scope.launch { lockResponder.handleBuyCommit(envelope, from) }
                return true
            }
            io.github.luka380.peermarket.shared.proto.MutexFrameType.LOCK_REPLY -> {
                buyOriginator.handleLockReply(envelope)
                return true
            }
        }
        return false
    }
}
