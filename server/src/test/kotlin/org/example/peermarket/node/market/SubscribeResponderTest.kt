package org.example.peermarket.node.market

import kotlinx.serialization.json.Json
import org.example.peermarket.node.log.MarketLogger
import org.example.peermarket.shared.proto.Envelope
import org.example.peermarket.shared.proto.MarketFrameType
import org.example.peermarket.shared.proto.SubNotifyBody
import org.example.peermarket.shared.proto.SubRegisterBody
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals

class SubscribeResponderTest {

    private val captured = mutableListOf<String>()
    @BeforeTest fun install() { MarketLogger.sink = { captured.add(it) } }
    @AfterTest  fun restore() { MarketLogger.sink = ::println; captured.clear() }

    @Test fun `handleRegister adds subscriber to store`() {
        val store = SubscriptionStore()
        val responder = SubscribeResponder(store)
        responder.handleRegister(
            Envelope(
                type = MarketFrameType.SUB_REGISTER,
                msgId = "m", from = "subA", to = "publisher",
                lamport = 1, epoch = 0, ttl = 1,
                body = Json.encodeToJsonElement(
                    SubRegisterBody.serializer(),
                    SubRegisterBody("subA", "10.0.0.5", 7100),
                ),
            ),
        )
        assertEquals(1, store.snapshot().size)
        assertEquals("subA", store.snapshot().first().nodeId)
    }

    @Test fun `handleNotify emits MARKET-NOTIFICATION`() {
        val responder = SubscribeResponder(SubscriptionStore())
        responder.handleNotify(
            Envelope(
                type = MarketFrameType.SUB_NOTIFY,
                msgId = "m", from = "publisher", to = "self",
                lamport = 2, epoch = 0, ttl = 1,
                body = Json.encodeToJsonElement(
                    SubNotifyBody.serializer(),
                    SubNotifyBody("publisher", "item-7"),
                ),
            ),
        )
        assertEquals("[MARKET-NOTIFICATION] node:publisher posted item_id:item-7", captured.single())
    }
}
