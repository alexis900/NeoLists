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
        assertTrue(Validation.normalizeServerUrl("ftp://example.org").isFailure)
        assertTrue(Validation.normalizeServerUrl("https://example.org/path?x=1").isFailure)
        assertTrue(Validation.normalizeServerUrl("https://user:pass@example.org").isFailure)
    }

    @Test
    fun `plain http is only accepted for local servers`() {
        assertTrue(Validation.normalizeServerUrl("http://lists.example.org/").isFailure)
        assertTrue(Validation.normalizeServerUrl("http://10.0.1.10/").isSuccess)
    }

    @Test
    fun `only a neoList meta response is accepted as a server`() {
        assertTrue(Validation.isValidServerMeta("neolist-server", "0.27.0", 100))
        assertTrue(!Validation.isValidServerMeta("other-service", "1.0.0", 100))
        assertTrue(!Validation.isValidServerMeta("neolist-server", "  ", 100))
        assertTrue(!Validation.isValidServerMeta("neolist-server", "0.27.0", 0))
        assertTrue(!Validation.isValidServerMeta("neolist-server", "0.27.0", 5000))
    }

    @Test
    fun `neoid issuer must be https and redirect must be loopback`() {
        assertEquals(
            "https://neoid.home.arpa",
            Validation.normalizeNeoIdIssuer("https://neoid.home.arpa/").getOrThrow()
        )
        assertTrue(Validation.normalizeNeoIdIssuer("http://neoid.home.arpa").isFailure)
        assertTrue(Validation.normalizeNeoIdIssuer("intent://neoid").isFailure)
        assertEquals(
            "127.0.0.1",
            Validation.validateNeoIdRedirectUri("http://127.0.0.1:53682/callback")
                .getOrThrow().host
        )
        assertTrue(Validation.validateNeoIdRedirectUri("http://0.0.0.0:53682/callback").isFailure)
        assertTrue(Validation.validateNeoIdRedirectUri("https://127.0.0.1:53682/callback").isFailure)
        assertTrue(Validation.validateNeoIdRedirectUri("http://127.0.0.1/callback").isFailure)
    }

    @Test
    fun `blank task title fails validation`() {
        assertTrue(Validation.validateTaskTitle("   ").isFailure)
        assertEquals("Buy milk", Validation.validateTaskTitle("  Buy milk  ").getOrThrow())
    }

    @Test
    fun `task location and attachment validation trim and reject bad input`() {
        assertEquals(null, Validation.validateTaskLocation("   ").getOrThrow())
        assertEquals("Casa", Validation.validateTaskLocation("  Casa  ").getOrThrow())
        assertTrue(Validation.validateTaskLocation("x".repeat(201)).isFailure)
        assertEquals(
            "https://example.test/parte.pdf",
            Validation.validateTaskAttachment(" https://example.test/parte.pdf ").getOrThrow()
        )
        assertEquals(null, Validation.validateTaskAttachment("").getOrThrow())
        assertTrue(Validation.validateTaskAttachment("javascript:alert(1)").isFailure)
        assertTrue(Validation.validateTaskAttachment("https://example.test/a b.pdf").isFailure)
    }
}
