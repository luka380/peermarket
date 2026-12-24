package io.github.luka380.peermarket.node.market

import kotlinx.serialization.json.Json
import io.github.luka380.peermarket.node.log.MarketLogger
import io.github.luka380.peermarket.node.transport.PeerAddress
import io.github.luka380.peermarket.shared.id.ItemId
import io.github.luka380.peermarket.shared.id.NodeId
import io.github.luka380.peermarket.shared.proto.Envelope
import io.github.luka380.peermarket.shared.proto.SubNotifyBody
import io.github.luka380.peermarket.shared.proto.SubRegisterBody

class SubscribeResponder(
    private val store: SubscriptionStore,
) {

    fun handleRegister(envelope: Envelope) {
        val body = Json.decodeFromJsonElement(SubRegisterBody.serializer(), envelope.body)
        store.add(
            PeerAddress(
                nodeId = body.subscriberNodeId,
                host = body.subscriberHost,
                port = body.subscriberPort,
            ),
        )
    }

    fun handleNotify(envelope: Envelope) {
        val body = Json.decodeFromJsonElement(SubNotifyBody.serializer(), envelope.body)
        MarketLogger.notification(
            publisher = NodeId(body.publisherId),
            itemId = ItemId(body.itemId),
        )
    }
}
