package com.jagapathi.immichtv.network

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.net.InetAddress

class LanServerDiscoveryTest {

    @Test
    fun `buildCandidateUrl formats IPv4, IPv6, and default ports cleanly`() {
        assertEquals("http://192.168.1.20:2283", NsdServerDiscovery.buildCandidateUrl("192.168.1.20", 2283, false))
        assertEquals("http://192.168.1.20", NsdServerDiscovery.buildCandidateUrl("192.168.1.20", 80, false))
        assertEquals("https://photos.local", NsdServerDiscovery.buildCandidateUrl("photos.local.", 443, true))
        assertEquals("http://[fd00::10]:2283", NsdServerDiscovery.buildCandidateUrl("fd00::10", 2283, false))
    }

    @Test
    fun `pickBestAddress prefers site-local IPv4 and ignores loopback`() {
        val loopback = InetAddress.getByName("127.0.0.1")
        val linkLocalV6 = InetAddress.getByName("fe80::1")
        val lanV4 = InetAddress.getByName("192.168.1.42")
        val publicV4 = InetAddress.getByName("198.51.100.10")

        assertNull(NsdServerDiscovery.pickBestAddress(listOf(loopback)))
        assertEquals(lanV4, NsdServerDiscovery.pickBestAddress(listOf(loopback, linkLocalV6, publicV4, lanV4)))
        assertEquals(publicV4, NsdServerDiscovery.pickBestAddress(listOf(linkLocalV6, publicV4)))
    }
}
