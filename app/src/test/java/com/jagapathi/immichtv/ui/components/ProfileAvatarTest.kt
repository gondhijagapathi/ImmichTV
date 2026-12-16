package com.jagapathi.immichtv.ui.components

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ProfileAvatarTest {

    @Test
    fun `avatarColorIndex stays in bounds even when hashCode is Int MIN_VALUE`() {
        val key = "polygenelubricants"
        assertEquals(Int.MIN_VALUE, key.hashCode())
        val index = avatarColorIndex(key)
        assertTrue("Expected non-negative palette index, got $index", index in 0..9)
    }
}
