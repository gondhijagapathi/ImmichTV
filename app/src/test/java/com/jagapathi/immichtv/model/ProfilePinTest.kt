package com.jagapathi.immichtv.model

import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ProfilePinTest {

    @Test
    fun `creates salted hash that verifies matching PIN and rejects others`() {
        val pinA = ProfilePin.create("1234", iterations = 100)
        val pinB = ProfilePin.create("1234", iterations = 100)

        assertNotEquals(pinA.saltBase64, pinB.saltBase64)
        assertNotEquals(pinA.hashBase64, pinB.hashBase64)
        assertTrue(pinA.verify("1234"))
        assertFalse(pinA.verify("1235"))
        assertFalse(pinA.verify("123"))
        assertFalse(pinA.verify("12345"))
        assertFalse(pinA.verify("abcd"))
        assertFalse(pinA.verify(""))
    }

    @Test
    fun `rejects invalid PIN format on creation and malformed stored data on verify`() {
        assertTrue(runCatching { ProfilePin.create("12") }.exceptionOrNull() is IllegalArgumentException)
        assertTrue(runCatching { ProfilePin.create("12a4") }.exceptionOrNull() is IllegalArgumentException)
        assertTrue(runCatching { ProfilePin.create("1234", iterations = 0) }.exceptionOrNull() is IllegalArgumentException)

        assertFalse(ProfilePin("not-base64!", "not-base64!", iterations = 100).verify("1234"))
        assertFalse(ProfilePin("", "", iterations = 100).verify("1234"))
        assertFalse(ProfilePin.create("1234", iterations = 100).copy(iterations = 0).verify("1234"))
    }

    @Test
    fun `serializes and deserializes cleanly`() {
        val original = ProfilePin.create("9042", iterations = 100)
        val decoded = Json.decodeFromString<ProfilePin>(Json.encodeToString(original))
        assertEquals(original, decoded)
        assertTrue(decoded.verify("9042"))
    }
}
