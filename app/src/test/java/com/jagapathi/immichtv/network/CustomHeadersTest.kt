package com.jagapathi.immichtv.network

import com.jagapathi.immichtv.model.CustomHeader
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class CustomHeadersTest {

    @Test
    fun `accepts valid proxy and Cloudflare Access headers`() {
        assertNull(validateCustomHeader("CF-Access-Client-Id", "abc123.access"))
        assertNull(validateCustomHeader("CF-Access-Client-Secret", "s3cr3t-value_123"))
        assertNull(validateCustomHeader("X-Custom-Auth", "token with spaces"))
    }

    @Test
    fun `rejects empty, malformed, reserved, duplicate, and overflowing headers`() {
        assertEquals(CustomHeaderError.EmptyName, validateCustomHeader("   ", "val"))
        assertEquals(CustomHeaderError.InvalidName, validateCustomHeader("Bad Header", "val"))
        assertEquals(CustomHeaderError.InvalidName, validateCustomHeader("X-Test:Inject", "val"))
        assertEquals(CustomHeaderError.ReservedName, validateCustomHeader("Authorization", "Bearer x"))
        assertEquals(CustomHeaderError.ReservedName, validateCustomHeader("X-API-KEY", "secret"))
        assertEquals(CustomHeaderError.ReservedName, validateCustomHeader("Host", "evil.com"))
        assertEquals(CustomHeaderError.ReservedName, validateCustomHeader("Content-Type", "text/plain"))
        assertEquals(CustomHeaderError.EmptyValue, validateCustomHeader("X-Test", "   "))
        assertEquals(CustomHeaderError.InvalidValue, validateCustomHeader("X-Test", "bad\r\nHeader: inject"))
        assertEquals(CustomHeaderError.InvalidValue, validateCustomHeader("X-Test", "non-ascii-\u00E9"))
        assertEquals(
            CustomHeaderError.DuplicateName,
            validateCustomHeader("cf-access-client-id", "v2", existingNames = listOf("CF-Access-Client-Id"))
        )
        val full = (1..MAX_CUSTOM_HEADERS).map { "X-H-$it" }
        assertEquals(CustomHeaderError.TooManyHeaders, validateCustomHeader("X-Extra", "v", existingNames = full))
    }

    @Test
    fun `sanitizeCustomHeaders filters invalid and reserved entries and deduplicates case-insensitively`() {
        val raw = listOf(
            CustomHeader("  CF-Access-Client-Id ", " id-1 "),
            CustomHeader("Authorization", "Bearer stolen"),
            CustomHeader("x-api-key", "stolen"),
            CustomHeader("Bad Name", "v"),
            CustomHeader("X-Bad-Val", "line1\nline2"),
            CustomHeader("cf-access-client-id", "id-2"),
            CustomHeader("X-Proxy-Token", "tok")
        )
        assertEquals(
            listOf(
                CustomHeader("cf-access-client-id", "id-2"),
                CustomHeader("X-Proxy-Token", "tok")
            ),
            sanitizeCustomHeaders(raw)
        )
    }
}
