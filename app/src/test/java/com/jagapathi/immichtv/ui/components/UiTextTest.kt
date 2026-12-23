package com.jagapathi.immichtv.ui.components

import com.jagapathi.immichtv.R
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Test
import java.util.Locale

class UiTextTest {

    @Test
    fun `equality and hashCode compare resource id and arguments`() {
        assertEquals(UiText(R.string.error_timeout), UiText(R.string.error_timeout))
        assertEquals(UiText(R.string.error_timeout).hashCode(), UiText(R.string.error_timeout).hashCode())
        assertEquals(UiText(R.string.error_server, 502), UiText(R.string.error_server, 502))
        assertEquals(
            UiText(R.string.error_load_photos, UiText(R.string.error_server, 502)),
            UiText(R.string.error_load_photos, UiText(R.string.error_server, 502))
        )

        assertNotEquals(UiText(R.string.error_timeout), UiText(R.string.error_ssl))
        assertNotEquals(UiText(R.string.error_server, 502), UiText(R.string.error_server, 503))
        assertNotEquals(
            UiText(R.string.error_load_photos, UiText(R.string.error_timeout)),
            UiText(R.string.error_load_photos, UiText(R.string.error_ssl))
        )
        assertFalse(UiText(R.string.error_timeout).equals(null))
        assertFalse(UiText(R.string.error_timeout).equals("not a UiText"))
    }

    @Test
    fun `defensively copies vararg arguments`() {
        val raw = arrayOf<Any>(502)
        val text = UiText(R.string.error_server, *raw)
        raw[0] = 503

        assertEquals(listOf<Any>(502), text.args)
    }

    @Test
    fun `resolveWith formats plain, parameterized, multi-arg, and nested resources`() {
        val templates = mapOf(
            R.string.error_timeout to "The server took too long to respond.",
            R.string.error_server to "The Immich server had an error (HTTP %1\$d). Try again later.",
            R.string.error_generic to "Something went wrong: %1\$s",
            R.string.error_load_photos to "Couldn't load your photos. %1\$s",
            R.string.viewer_position to "%1\$s of %2\$s"
        )
        val get: (Int) -> String = { resId -> templates.getValue(resId) }
        val format: (Int, Array<Any>) -> String = { resId, args ->
            String.format(Locale.US, templates.getValue(resId), *args)
        }

        assertEquals(
            "The server took too long to respond.",
            UiText(R.string.error_timeout).resolveWith(get, format)
        )
        assertEquals(
            "Couldn't load your photos. The Immich server had an error (HTTP 502). Try again later.",
            UiText(R.string.error_load_photos, UiText(R.string.error_server, 502)).resolveWith(get, format)
        )
        assertEquals(
            "Couldn't load your photos. Something went wrong: bad %s \$1",
            UiText(R.string.error_load_photos, UiText(R.string.error_generic, "bad %s \$1")).resolveWith(get, format)
        )
        assertEquals(
            "1 of The server took too long to respond.",
            UiText(R.string.viewer_position, "1", UiText(R.string.error_timeout)).resolveWith(get, format)
        )
    }

    @Test
    fun `zero-arg resolution bypasses String format so literal percent signs are safe`() {
        val text = UiText(R.string.error_timeout)
        val resolved = text.resolveWith(
            get = { "100% done (%s literal)" },
            format = { _, _ -> error("format should not be called for zero-arg UiText") }
        )

        assertEquals("100% done (%s literal)", resolved)
    }
}
