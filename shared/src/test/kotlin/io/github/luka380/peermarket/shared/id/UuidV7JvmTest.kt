package io.github.luka380.peermarket.shared.id

import java.util.UUID
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

class UuidV7JvmTest {

    @Test fun `newString returns a valid UUID`() {
        val s = UuidV7.newString()
        val parsed = UUID.fromString(s)
        assertEquals(s, parsed.toString())
    }

    @Test fun `newString returns version 7`() {
        val parsed = UUID.fromString(UuidV7.newString())
        val version = (parsed.mostSignificantBits shr 12) and 0xF
        assertEquals(7L, version)
    }

    @Test fun `successive ids are time-ordered`() {
        val a = UuidV7.newString()
        Thread.sleep(5)
        val b = UuidV7.newString()
        assertNotEquals(a, b)
        assertTrue(a < b, "expected $a < $b lexically (UUIDv7 is time-ordered)")
    }
}
