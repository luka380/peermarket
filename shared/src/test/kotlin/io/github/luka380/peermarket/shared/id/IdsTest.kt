package io.github.luka380.peermarket.shared.id

import kotlin.test.Test
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

class IdsTest {

    @Test fun `factories produce distinct values`() {
        assertNotEquals(newNodeId(), newNodeId())
        assertNotEquals(newItemId(), newItemId())
        assertNotEquals(newShardId(), newShardId())
        assertNotEquals(newRequestId(), newRequestId())
        assertNotEquals(newSubscriptionId(), newSubscriptionId())
    }

    @Test fun `factories produce non-empty strings`() {
        assertTrue(newNodeId().value.isNotBlank())
        assertTrue(newItemId().value.isNotBlank())
        assertTrue(newShardId().value.isNotBlank())
    }
}
