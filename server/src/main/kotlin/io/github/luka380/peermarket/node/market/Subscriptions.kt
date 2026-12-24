package io.github.luka380.peermarket.node.market

import io.github.luka380.peermarket.node.NodeRuntime
import io.github.luka380.peermarket.node.config.Address
import io.github.luka380.peermarket.node.log.EventLog
import io.github.luka380.peermarket.shared.ItemId
import io.github.luka380.peermarket.shared.NodeId
import io.github.luka380.peermarket.shared.Peer
import io.github.luka380.peermarket.shared.protocol.Notify
import io.github.luka380.peermarket.shared.protocol.Publication
import io.github.luka380.peermarket.shared.protocol.Subscribe
import io.github.luka380.peermarket.shared.protocol.SubscribeReply

/** The listings of this node, numbered, for those who have subscribed to it. */
class Publisher(private val runtime: NodeRuntime, private val tell: (NodeId, Notify) -> Unit) {
    private val publications = ArrayDeque<Publication>()
    private val subscribers = HashMap<NodeId, Long>()
    private var latest = 0L

    /** Subscribers are told at once. Those who miss the message notice the gap in the numbers and ask again. */
    fun publish(item: ItemId) {
        val publication = Publication(++latest, item)
        publications += publication
        if (publications.size > MAX_REMEMBERED) publications.removeFirst()
        subscribers.values.removeIf { it < runtime.now() - EXPIRE_MS }
        subscribers.keys.forEach { tell(it, Notify(publication)) }
    }

    fun answer(from: NodeId, request: Subscribe): SubscribeReply {
        subscribers[from] = runtime.now()
        val after = request.after ?: latest
        return SubscribeReply(latest, publications.filter { it.number > after })
    }

    private companion object {
        const val MAX_REMEMBERED = 1_000
        const val EXPIRE_MS = 60_000L
    }
}

/**
 * The nodes to which this node has subscribed, by address. A subscription is renewed all the time, so it survives lost
 * messages, a split of the network, and a restart of the publisher.
 */
class Subscriptions(
    private val self: Peer,
    private val probe: suspend (Address) -> Peer?,
    private val ask: suspend (NodeId, Subscribe) -> SubscribeReply?,
    private val log: EventLog,
) {
    private class Subscription(var publisher: Peer) {
        var last: Long? = null
    }

    private val subscriptions = LinkedHashMap<Address, Subscription>()

    suspend fun subscribe(address: Address) {
        val publisher = probe(address)
        when {
            address == Address(self.host, self.port) || publisher?.id == self.id -> {
                log.subscribeFailed("$address", "THIS_IS_MYSELF")
            }

            publisher == null -> log.subscribeFailed("$address", "UNREACHABLE")

            else -> {
                // The same node may have been named in another way before. Its news should be shown only once.
                val existing = subscriptions.values.find { it.publisher.id == publisher.id }
                val subscription = existing ?: Subscription(publisher)
                subscriptions[address] = subscription
                if (renew(subscription)) {
                    log.subscribed(publisher.id)
                } else {
                    subscriptions -= address
                    log.subscribeFailed("$address", "UNREACHABLE")
                }
            }
        }
    }

    fun unsubscribe(address: Address): Boolean =
        (subscriptions.remove(address) != null).also { if (it) log.unsubscribed("$address") }

    suspend fun round() {
        for ((address, subscription) in subscriptions.toList()) {
            if (renew(subscription)) continue
            val publisher = probe(address) ?: continue
            if (publisher.id != subscription.publisher.id) {
                // The publisher was restarted. Everything it has listed since then is news.
                subscription.publisher = publisher
                subscription.last = 0
                if (renew(subscription)) log.subscribed(publisher.id)
            }
        }
    }

    /** Returns true if there is a gap before this notification, so that [round] should not wait for its turn. */
    fun onNotify(from: NodeId, notice: Notify): Boolean {
        val subscription = subscriptions.values.find { it.publisher.id == from } ?: return false
        val last = subscription.last ?: return true
        if (notice.publication.number > last + 1) return true
        show(subscription, listOf(notice.publication))
        return false
    }

    private suspend fun renew(subscription: Subscription): Boolean {
        val reply = ask(subscription.publisher.id, Subscribe(subscription.last)) ?: return false
        val last = subscription.last ?: reply.latest.also { subscription.last = it }
        // A seller remembers only its newest listings.
        val forgotten = (reply.missed.minOfOrNull { it.number } ?: 0) - last - 1
        if (forgotten > 0) {
            log.node("$forgotten older listings of ${subscription.publisher.id} were missed, search finds them")
        }
        show(subscription, reply.missed)
        return true
    }

    private fun show(subscription: Subscription, publications: List<Publication>) {
        for (publication in publications.sortedBy { it.number }) {
            if (publication.number <= (subscription.last ?: 0)) continue
            subscription.last = publication.number
            log.notification(subscription.publisher.id, publication.item)
        }
    }

    companion object {
        const val ROUND_MS = 5_000L
    }
}
