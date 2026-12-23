package com.jagapathi.immichtv.network

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.content.ContextCompat
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/**
 * Trims user input down to a usable server address, or returns null if it isn't an
 * http(s) URL. The scheme is required rather than guessed: guessing http would send the
 * credentials in plain text to servers that expect https.
 */
fun normalizeServerUrl(input: String): String? {
    val url = input.trim().trimEnd('/')
    val parsed = url.toHttpUrlOrNull() ?: return null
    if (parsed.encodedQuery != null || parsed.encodedFragment != null ||
        parsed.username.isNotEmpty() || parsed.password.isNotEmpty()
    ) {
        return null
    }
    return url
}

/**
 * Reports whether [input] points to a LAN address (private IPv4/IPv6, link-local, CGNAT, mDNS,
 * local-only suffix, or single-label hostname) that requires `ACCESS_LOCAL_NETWORK` on Android 17+.
 * Loopback addresses are excluded because traffic never leaves the device.
 */
fun isLocalNetworkUrl(input: String): Boolean {
    val host = normalizeServerUrl(input)?.toHttpUrlOrNull()?.host?.trimEnd('.')?.lowercase()
        ?: return false
    if (host == "localhost") return false
    if (':' in host) return isLocalIpv6(host)
    parseIpv4(host)?.let { return isLocalIpv4(it) }
    if ('.' !in host) return true
    return LOCAL_HOST_SUFFIXES.any { host.endsWith(it) }
}

/**
 * True on Android 17+ when [serverUrl] targets a local-network host and the runtime
 * `ACCESS_LOCAL_NETWORK` permission has not been granted yet. Always false on Android 9-16.
 */
internal fun Context.needsLocalNetworkPermission(serverUrl: String): Boolean {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.CINNAMON_BUN) return false
    if (!isLocalNetworkUrl(serverUrl)) return false
    return ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_LOCAL_NETWORK) !=
        PackageManager.PERMISSION_GRANTED
}

private fun parseIpv4(host: String): IntArray? {
    val parts = host.split('.')
    if (parts.size != 4) return null
    val octets = IntArray(4)
    for (i in 0 until 4) {
        val value = parts[i].toIntOrNull() ?: return null
        if (value !in 0..255) return null
        octets[i] = value
    }
    return octets
}

private fun isLocalIpv4(octets: IntArray): Boolean {
    val a = octets[0]
    val b = octets[1]
    return when {
        a == 10 -> true
        a == 172 && b in 16..31 -> true
        a == 192 && b == 168 -> true
        a == 169 && b == 254 -> true
        a == 100 && b in 64..127 -> true
        else -> false
    }
}

private fun isLocalIpv6(host: String): Boolean {
    val zoneStripped = host.substringBefore('%')
    if (zoneStripped == "::1") return false
    // IPv4-mapped IPv6 addresses normalized by OkHttp (e.g. ::ffff:192.168.1.10 or ::ffff:c0a8:10a).
    if (zoneStripped.startsWith("::ffff:")) {
        val tail = zoneStripped.removePrefix("::ffff:")
        parseIpv4(tail)?.let { return isLocalIpv4(it) }
        val hexParts = tail.split(':')
        if (hexParts.size == 2) {
            val hi = hexParts[0].toIntOrNull(16)
            val lo = hexParts[1].toIntOrNull(16)
            if (hi != null && lo != null && hi in 0..0xffff && lo in 0..0xffff) {
                return isLocalIpv4(intArrayOf(hi ushr 8, hi and 0xff, lo ushr 8, lo and 0xff))
            }
        }
    }
    if (zoneStripped.startsWith(':')) return false
    val firstHextet = zoneStripped.substringBefore(':').toIntOrNull(16) ?: return false
    // Unique local (fc00::/7) or link-local (fe80::/10).
    return (firstHextet and 0xfe00) == 0xfc00 || (firstHextet and 0xffc0) == 0xfe80
}

private val LOCAL_HOST_SUFFIXES = listOf(
    ".local",
    ".lan",
    ".home",
    ".home.arpa",
    ".internal",
    ".localdomain"
)
