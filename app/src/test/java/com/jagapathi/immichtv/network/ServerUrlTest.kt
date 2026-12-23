package com.jagapathi.immichtv.network

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ServerUrlTest {

    @Test
    fun `keeps valid urls and trims whitespace and trailing slashes`() {
        assertEquals("https://photos.example.com", normalizeServerUrl("  https://photos.example.com/ "))
        assertEquals("http://192.168.1.20:2283/api", normalizeServerUrl("http://192.168.1.20:2283/api/"))
    }

    @Test
    fun `rejects input without an http scheme`() {
        assertNull(normalizeServerUrl("192.168.1.20:2283"))
        assertNull(normalizeServerUrl("photos.example.com"))
        assertNull(normalizeServerUrl("ftp://photos.example.com"))
        assertNull(normalizeServerUrl(""))
    }

    @Test
    fun `rejects queries, fragments, and embedded credentials`() {
        assertNull(normalizeServerUrl("https://photos.example.com?foo=bar"))
        assertNull(normalizeServerUrl("https://photos.example.com/#section"))
        assertNull(normalizeServerUrl("https://user:pass@photos.example.com"))
        assertNull(normalizeServerUrl("https://user@photos.example.com"))
    }

    @Test
    fun `detects RFC 1918, link-local, and CGNAT IPv4 addresses as local network`() {
        assertTrue(isLocalNetworkUrl("http://10.0.0.1:2283"))
        assertTrue(isLocalNetworkUrl("http://10.255.255.254:2283"))
        assertTrue(isLocalNetworkUrl("http://172.16.0.1:2283"))
        assertTrue(isLocalNetworkUrl("http://172.31.255.254:2283"))
        assertTrue(isLocalNetworkUrl("http://192.168.1.20:2283"))
        assertTrue(isLocalNetworkUrl("http://169.254.1.1:2283"))
        assertTrue(isLocalNetworkUrl("http://100.64.0.1:2283"))
        assertTrue(isLocalNetworkUrl("http://100.127.255.254:2283"))

        assertFalse(isLocalNetworkUrl("http://172.15.255.254:2283"))
        assertFalse(isLocalNetworkUrl("http://172.32.0.1:2283"))
        assertFalse(isLocalNetworkUrl("http://100.63.255.254:2283"))
        assertFalse(isLocalNetworkUrl("http://100.128.0.1:2283"))
        assertFalse(isLocalNetworkUrl("http://192.169.1.1:2283"))
        assertFalse(isLocalNetworkUrl("https://8.8.8.8"))
        assertFalse(isLocalNetworkUrl("https://1.1.1.1"))
    }

    @Test
    fun `detects IPv6 ULA, link-local, and IPv4-mapped LAN addresses`() {
        assertTrue(isLocalNetworkUrl("http://[fc00::1]:2283"))
        assertTrue(isLocalNetworkUrl("http://[fd12:3456:789a::1]:2283"))
        assertTrue(isLocalNetworkUrl("http://[fe80::1]:2283"))
        assertTrue(isLocalNetworkUrl("http://[::ffff:192.168.1.10]:2283"))
        assertTrue(isLocalNetworkUrl("http://[::ffff:10.0.0.5]:2283"))

        assertFalse(isLocalNetworkUrl("http://[2001:4860:4860::8888]:2283"))
        assertFalse(isLocalNetworkUrl("http://[::ffff:8.8.8.8]:2283"))
    }

    @Test
    fun `detects single-label and local suffix hostnames`() {
        assertTrue(isLocalNetworkUrl("http://nas:2283"))
        assertTrue(isLocalNetworkUrl("http://immich:2283/"))
        assertTrue(isLocalNetworkUrl("http://immich.local:2283"))
        assertTrue(isLocalNetworkUrl("https://photos.lan"))
        assertTrue(isLocalNetworkUrl("https://immich.home"))
        assertTrue(isLocalNetworkUrl("https://immich.home.arpa"))
        assertTrue(isLocalNetworkUrl("https://immich.internal"))
        assertTrue(isLocalNetworkUrl("https://immich.localdomain"))
        assertTrue(isLocalNetworkUrl("http://IMMICH.LOCAL.:2283"))
    }

    @Test
    fun `excludes loopback, public domains, and invalid urls`() {
        assertFalse(isLocalNetworkUrl("http://localhost:2283"))
        assertFalse(isLocalNetworkUrl("http://127.0.0.1:2283"))
        assertFalse(isLocalNetworkUrl("http://[::1]:2283"))
        assertFalse(isLocalNetworkUrl("https://photos.example.com"))
        assertFalse(isLocalNetworkUrl("https://immich.mycloud.org:2283"))
        assertFalse(isLocalNetworkUrl("not-a-url"))
        assertFalse(isLocalNetworkUrl(""))
    }
}
