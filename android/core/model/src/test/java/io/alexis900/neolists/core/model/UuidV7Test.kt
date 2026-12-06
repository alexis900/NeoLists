package io.alexis900.neolists.core.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.UUID

class UuidV7Test {
    @Test
    fun `generated UUIDv7 has version 7 and IETF variant`() {
        val raw = UuidV7.generate(1_700_000_000_000L)
        val parsed = UUID.fromString(raw)
        assertEquals(7, parsed.version())
        assertEquals(2, parsed.variant())
    }

    @Test
    fun `later timestamp sorts lexicographically after earlier timestamp`() {
        val earlier = UuidV7.generate(1_700_000_000_000L)
        val later = UuidV7.generate(1_700_000_000_050L)
        assertNotEquals(earlier, later)
        assertTrue(later > earlier)
    }
}
