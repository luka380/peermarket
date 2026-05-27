package org.example.peermarket.node.market

import kotlinx.serialization.json.Json
import org.example.peermarket.node.log.MarketLogger
import org.example.peermarket.node.transport.PeerAddress
import org.example.peermarket.shared.id.ItemId
import org.example.peermarket.shared.id.NodeId
import org.example.peermarket.shared.proto.Envelope
import org.example.peermarket.shared.proto.SubNotifyBody
import org.example.peermarket.shared.proto.SubRegisterBody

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
