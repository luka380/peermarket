package io.github.luka380.peermarket.shared.proto

import kotlinx.serialization.json.Json
import kotlin.test.Test
import kotlin.test.assertEquals

class ShardFramesJsonTest {

    private val j = Json { encodeDefaults = true }

    @Test fun `membership gossip round trip`() {
        val b = MembershipGossipBody(
            epoch = 3, lamport = 99,
            entries = listOf(
                MembershipEntry(0, listOf("a", "b", "c")),
                MembershipEntry(7, listOf("c", "d")),
            ),
        )
        val back = j.decodeFromString(MembershipGossipBody.serializer(), j.encodeToString(MembershipGossipBody.serializer(), b))
        assertEquals(b, back)
    }

    @Test fun `list_item body round trip`() {
        val b = ListItemBody(itemId = "i", name = "Brz Telefon", qty = 4, ownerId = "node-a", epoch = 1, lamport = 7)
        val back = j.decodeFromString(ListItemBody.serializer(), j.encodeToString(ListItemBody.serializer(), b))
        assertEquals(b, back)
    }

    @Test fun `replicate_item body round trip`() {
        val b = ReplicateItemBody(itemId = "i", name = "x", qty = 1, ownerId = "n", epoch = 1, lamport = 7)
        val back = j.decodeFromString(ReplicateItemBody.serializer(), j.encodeToString(ReplicateItemBody.serializer(), b))
        assertEquals(b, back)
    }

    @Test fun `list_item_ack body round trip`() {
        val ok = ListItemAckBody(itemId = "i", accepted = true)
        val no = ListItemAckBody(itemId = "i", accepted = false, reason = "quorum_failed")
        assertEquals(ok, j.decodeFromString(ListItemAckBody.serializer(), j.encodeToString(ListItemAckBody.serializer(), ok)))
        assertEquals(no, j.decodeFromString(ListItemAckBody.serializer(), j.encodeToString(ListItemAckBody.serializer(), no)))
    }
}
