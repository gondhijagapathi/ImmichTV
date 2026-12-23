package com.jagapathi.immichtv.ui.components

import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class QrCodeGeneratorTest {

    @Test
    fun `encodes valid URLs into square boolean QR matrices with dark and light modules`() {
        val matrix = encodeQrMatrix("http://192.168.1.50:48123/pair/abc123")
        assertNotNull(matrix)
        assertTrue(matrix!!.size >= 21)

        var darkCount = 0
        var lightCount = 0
        for (y in 0 until matrix.size) {
            for (x in 0 until matrix.size) {
                if (matrix[x, y]) darkCount++ else lightCount++
            }
        }
        assertTrue(darkCount > 0)
        assertTrue(lightCount > 0)
    }

    @Test
    fun `returns null for blank input`() {
        assertNull(encodeQrMatrix(""))
        assertNull(encodeQrMatrix("   "))
    }
}
