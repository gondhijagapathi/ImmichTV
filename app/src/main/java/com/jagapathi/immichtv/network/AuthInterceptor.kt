package com.jagapathi.immichtv.network

import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.Interceptor
import okhttp3.Response

/**
 * Installed as a network interceptor so each HTTP hop — including redirects — is checked against
 * the active profile's origin. Adds the bearer token for the active server and strips any
 * carried-over `Authorization` header from requests to other origins.
 */
class AuthInterceptor(private val config: ImmichApiConfig) : Interceptor {

    private class CachedServer(val rawUrl: String, val parsed: HttpUrl?)
    private class CachedBearer(val token: String, val header: String)

    @Volatile
    private var cachedServer: CachedServer? = null

    @Volatile
    private var cachedBearer: CachedBearer? = null

    override fun intercept(chain: Interceptor.Chain): Response {
        val request = chain.request()
        val credentials = config.credentials
        val token = credentials?.accessToken
        if (token == null) cachedBearer = null
        val server = credentials?.serverUrl?.let(::parsedServerUrl) ?: run {
            cachedServer = null
            null
        }

        if (server == null || !request.url.hasSameOrigin(server)) {
            if (request.header(AUTHORIZATION_HEADER) == null) return chain.proceed(request)
            return chain.proceed(request.newBuilder().removeHeader(AUTHORIZATION_HEADER).build())
        }
        if (token == null || request.header(AUTHORIZATION_HEADER) != null) {
            return chain.proceed(request)
        }
        return chain.proceed(request.newBuilder().header(AUTHORIZATION_HEADER, cachedBearer(token)).build())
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

    private fun HttpUrl.hasSameOrigin(other: HttpUrl) =
        scheme == other.scheme && host == other.host && port == other.port

    companion object {
        const val AUTHORIZATION_HEADER = "Authorization"
        fun bearer(token: String) = "Bearer $token"
    }
}
