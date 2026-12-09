package io.alexis900.neolists.core.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ValidationTest {
    @Test
    fun `server url normalization adds trailing slash and https when missing`() {
        assertEquals(
            "http://10.0.1.10:8080/",
            Validation.normalizeServerUrl("http://10.0.1.10:8080/").getOrThrow()
        )
        assertEquals(
            "https://lists.example.org/",
            Validation.normalizeServerUrl("lists.example.org").getOrThrow()
        )
    }

    @Test
    fun `local server addresses default to http and keep their port`() {
        assertEquals(
            "http://10.0.1.10:8082/",
            Validation.normalizeServerUrl("10.0.1.10:8082").getOrThrow()
        )
        assertEquals(
            "http://localhost:8080/",
            Validation.normalizeServerUrl("localhost:8080").getOrThrow()
        )
    }

    @Test
    fun `pasted api version suffix is removed`() {
        assertEquals(
            "https://neolist.home.arpa/",
            Validation.normalizeServerUrl("https://neolist.home.arpa/v1").getOrThrow()
        )
        assertEquals(
            "https://10.0.1.10/neolist/",
            Validation.normalizeServerUrl("https://10.0.1.10/neolist/v1/").getOrThrow()
        )
    }

    @Test
    fun `malformed server url fails validation`() {
        assertTrue(Validation.normalizeServerUrl("   ").isFailure)
        assertTrue(Validation.normalizeServerUrl("http://").isFailure)
    }

    @Test
    fun `blank task title fails validation`() {
        assertTrue(Validation.validateTaskTitle("   ").isFailure)
        assertEquals("Buy milk", Validation.validateTaskTitle("  Buy milk  ").getOrThrow())
    }
}
