package io.github.luka380.peermarket.node.market

import io.github.luka380.peermarket.node.config.Address
import io.github.luka380.peermarket.node.log.EventLog
import io.github.luka380.peermarket.shared.ItemId
import io.github.luka380.peermarket.shared.NodeId
import io.github.luka380.peermarket.shared.Peer
import io.github.luka380.peermarket.shared.protocol.Publication
import io.github.luka380.peermarket.shared.protocol.SubscribeReply
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals

class SubscriptionsTest {
    @Test
    fun `whoever was away for so long that the seller no longer remembers everything is told how much is missing`() =
        runTest {
            val seller = Peer(NodeId("seller"), "there", 1)
            var reply = SubscribeReply(5, emptyList())
            val lines = ArrayList<String>()
            val log = EventLog().also { it.listen(lines::add) }
            val subscriptions = Subscriptions(Peer(NodeId("me"), "here", 1), { seller }, { _, _ -> reply }, log)
            subscriptions.subscribe(Address("there", 1))
            lines.clear()

            reply = SubscribeReply(9, listOf(Publication(8, ItemId("a")), Publication(9, ItemId("b"))))
            repeat(2) { subscriptions.round() }
            assertEquals(
                listOf(
                    "[NODE] 2 older listings of seller were missed, search finds them",
                    "[MARKET-NOTIFICATION] node:seller posted item_id:a",
                    "[MARKET-NOTIFICATION] node:seller posted item_id:b",
                ),
                lines,
            )

            // Without a gap there is nothing to say about one.
            lines.clear()
            reply = SubscribeReply(10, listOf(Publication(10, ItemId("c"))))
            subscriptions.round()
            assertEquals(listOf("[MARKET-NOTIFICATION] node:seller posted item_id:c"), lines)
        }
}
