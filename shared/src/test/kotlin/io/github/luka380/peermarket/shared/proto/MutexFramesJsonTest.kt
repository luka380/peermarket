package io.github.luka380.peermarket.shared.proto

import kotlinx.serialization.json.Json
import kotlin.test.Test
import kotlin.test.assertEquals

class MutexFramesJsonTest {

    private val j = Json { encodeDefaults = true }

    @Test fun `lock request round trip`() {
        val b = LockRequestBody(itemId = "i", buyerId = "B", requestTs = 7L, requestedQty = 2)
        val back = j.decodeFromString(LockRequestBody.serializer(), j.encodeToString(LockRequestBody.serializer(), b))
        assertEquals(b, back)
    }

    @Test fun `lock reply round trip`() {
        val b = LockReplyBody(itemId = "i", buyerId = "B", requestTs = 7L,
            currentQty = 5, itemEpoch = 1, itemLamport = 10, itemName = "Phone", itemOwnerId = "O")
        val back = j.decodeFromString(LockReplyBody.serializer(), j.encodeToString(LockReplyBody.serializer(), b))
        assertEquals(b, back)
    }

    @Test fun `buy commit round trip`() {
        val ok = BuyCommitBody(itemId = "i", buyerId = "B", requestTs = 7L,
            accepted = true, newQty = 3, newEpoch = 1, newLamport = 11)
        val no = BuyCommitBody(itemId = "i", buyerId = "B", requestTs = 7L,
            accepted = false, newQty = 5, newEpoch = 1, newLamport = 11)
        assertEquals(ok, j.decodeFromString(BuyCommitBody.serializer(), j.encodeToString(BuyCommitBody.serializer(), ok)))
        assertEquals(no, j.decodeFromString(BuyCommitBody.serializer(), j.encodeToString(BuyCommitBody.serializer(), no)))
    }
}
