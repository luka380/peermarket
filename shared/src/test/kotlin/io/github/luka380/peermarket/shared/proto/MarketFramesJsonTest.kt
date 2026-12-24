package io.github.luka380.peermarket.shared.proto

import kotlinx.serialization.json.Json
import kotlin.test.Test
import kotlin.test.assertEquals

class MarketFramesJsonTest {

    private val j = Json { encodeDefaults = true }

    @Test fun `search query round trip`() {
        val b = SearchQueryBody(query = "Telefon")
        val back = j.decodeFromString(SearchQueryBody.serializer(), j.encodeToString(SearchQueryBody.serializer(), b))
        assertEquals(b, back)
    }

    @Test fun `search result with multiple items round trip`() {
        val b = SearchResultBody(
            matches = listOf(
                SearchResultItem("i1", "Telefon", 3, "owner", 1, 10),
                SearchResultItem("i2", "Telefon Pro", 2, "owner", 1, 11),
            )
        )
        val back = j.decodeFromString(SearchResultBody.serializer(), j.encodeToString(SearchResultBody.serializer(), b))
        assertEquals(b, back)
    }

    @Test fun `sub register round trip`() {
        val b = SubRegisterBody(subscriberNodeId = "n", subscriberHost = "10.55.0.21", subscriberPort = 7001)
        val back = j.decodeFromString(SubRegisterBody.serializer(), j.encodeToString(SubRegisterBody.serializer(), b))
        assertEquals(b, back)
    }

    @Test fun `sub notify round trip`() {
        val b = SubNotifyBody(publisherId = "p", itemId = "i")
        val back = j.decodeFromString(SubNotifyBody.serializer(), j.encodeToString(SubNotifyBody.serializer(), b))
        assertEquals(b, back)
    }
}
