package com.jagapathi.immichtv.network

import com.jagapathi.immichtv.model.AuthMethod
import com.jagapathi.immichtv.model.CustomHeader
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.Interceptor
import okhttp3.Response
import java.util.concurrent.ConcurrentHashMap

/**
 * Installed as a network interceptor so each HTTP hop — including redirects — is checked against
 * the active profile's origin. Adds either the bearer token or `x-api-key` plus any configured
 * custom HTTP headers for the active server, and strips all auth and custom headers from requests
 * to other origins.
 */
class AuthInterceptor(private val config: ImmichApiConfig) : Interceptor {

    private class CachedServer(val rawUrl: String, val parsed: HttpUrl?)
    private class CachedBearer(val token: String, val header: String)
    private class CachedHeaders(val raw: List<CustomHeader>, val sanitized: List<CustomHeader>)

    @Volatile
    private var cachedServer: CachedServer? = null

    @Volatile
    private var cachedBearer: CachedBearer? = null

    @Volatile
    private var cachedHeaders: CachedHeaders? = null

    /**
     * Thread-safe set of lowercase custom header names ever attached by this interceptor so even
     * if credentials rotate or clear mid-redirect, a carried-over proxy secret is still stripped
     * on other origins or removed on same-origin redirects after header removal.
     */
    private val seenCustomHeaderNames: MutableSet<String> = ConcurrentHashMap.newKeySet()

    override fun intercept(chain: Interceptor.Chain): Response {
        val request = chain.request()
        val credentials = config.credentials
        val token = credentials?.accessToken
        if (token == null || credentials.authMethod != AuthMethod.SessionToken) {
            cachedBearer = null
        }
        val server = credentials?.serverUrl?.let(::parsedServerUrl) ?: run {
            cachedServer = null
            null
        }
        val customHeaders = if (credentials == null || credentials.customHeaders.isEmpty()) {
            cachedHeaders = null
            emptyList()
        } else {
            sanitizedHeaders(credentials.customHeaders)
        }

        if (server == null || !request.url.hasSameOrigin(server)) {
            val stripCustomNames = HashSet<String>(seenCustomHeaderNames.size + customHeaders.size)
            stripCustomNames.addAll(seenCustomHeaderNames)
            for (entry in customHeaders) stripCustomNames.add(entry.name.lowercase())
            val needsStrip = request.header(AUTHORIZATION_HEADER) != null ||
                request.header(API_KEY_HEADER) != null ||
                request.headers.names().any { it.lowercase() in stripCustomNames }
            if (!needsStrip) return chain.proceed(request)
            val cleaned = request.newBuilder()
                .removeHeader(AUTHORIZATION_HEADER)
                .removeHeader(API_KEY_HEADER)
            for (headerName in request.headers.names()) {
                if (headerName.lowercase() in stripCustomNames) {
                    cleaned.removeHeader(headerName)
                }
            }
            return chain.proceed(cleaned.build())
        }

        val builder = request.newBuilder()
        var modified = false

        if (token != null) {
            when (credentials.authMethod) {
                AuthMethod.SessionToken -> {
                    if (request.header(API_KEY_HEADER) != null) {
                        builder.removeHeader(API_KEY_HEADER)
                        modified = true
                    }
                    if (isValidHeaderValue(token)) {
                        val expected = cachedBearer(token)
                        if (request.header(AUTHORIZATION_HEADER) != expected) {
                            builder.header(AUTHORIZATION_HEADER, expected)
                            modified = true
                        }
                    } else if (request.header(AUTHORIZATION_HEADER) != null) {
                        builder.removeHeader(AUTHORIZATION_HEADER)
                        modified = true
                    }
                }
                AuthMethod.ApiKey -> {
                    if (request.header(AUTHORIZATION_HEADER) != null) {
                        builder.removeHeader(AUTHORIZATION_HEADER)
                        modified = true
                    }
                    if (isValidHeaderValue(token)) {
                        if (request.header(API_KEY_HEADER) != token) {
                            builder.header(API_KEY_HEADER, token)
                            modified = true
                        }
                    } else if (request.header(API_KEY_HEADER) != null) {
                        builder.removeHeader(API_KEY_HEADER)
                        modified = true
                    }
                }
            }
        } else {
            if (request.header(AUTHORIZATION_HEADER) != null) {
                builder.removeHeader(AUTHORIZATION_HEADER)
                modified = true
            }
            if (request.header(API_KEY_HEADER) != null) {
                builder.removeHeader(API_KEY_HEADER)
                modified = true
            }
        }

        val currentLowerNames = if (customHeaders.isEmpty()) {
            emptySet()
        } else {
            customHeaders.mapTo(HashSet(customHeaders.size)) { it.name.lowercase() }
        }

        // Remove any previously attached custom headers that were deleted from the active profile
        // so same-origin redirects mid-rotation never mix old and new proxy headers.
        if (seenCustomHeaderNames.isNotEmpty()) {
            for (existingName in request.headers.names()) {
                val lower = existingName.lowercase()
                if (lower in seenCustomHeaderNames && lower !in currentLowerNames) {
                    builder.removeHeader(existingName)
                    modified = true
                }
            }
        }

        if (customHeaders.isNotEmpty()) {
            for (entry in customHeaders) {
                seenCustomHeaderNames.add(entry.name.lowercase())
                val currentValue = request.header(entry.name)
                if (currentValue != entry.value) {
                    builder.header(entry.name, entry.value)
                    modified = true
                }
            }
        }

        return chain.proceed(if (modified) builder.build() else request)
    }

    private fun parsedServerUrl(rawUrl: String): HttpUrl? {
        val existing = cachedServer
        if (existing != null && existing.rawUrl == rawUrl) return existing.parsed
        return rawUrl.trim().toHttpUrlOrNull().also { cachedServer = CachedServer(rawUrl, it) }
    }

    private fun cachedBearer(token: String): String {
        val existing = cachedBearer
        if (existing != null && existing.token == token) return existing.header
        return bearer(token).also { cachedBearer = CachedBearer(token, it) }
    }

    private fun sanitizedHeaders(raw: List<CustomHeader>): List<CustomHeader> {
        val existing = cachedHeaders
        if (existing != null && existing.raw == raw) return existing.sanitized
        return sanitizeCustomHeaders(raw).also { cachedHeaders = CachedHeaders(raw, it) }
    }

    private fun HttpUrl.hasSameOrigin(other: HttpUrl) =
        scheme == other.scheme && host == other.host && port == other.port

    companion object {
        const val AUTHORIZATION_HEADER = "Authorization"
        const val API_KEY_HEADER = "x-api-key"
        fun bearer(token: String) = "Bearer $token"
    }
}
