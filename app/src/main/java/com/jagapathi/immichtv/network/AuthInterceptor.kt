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
    override fun intercept(chain: Interceptor.Chain): Response {
        val request = chain.request()
        val credentials = config.credentials
        val token = credentials?.accessToken
        val server = credentials?.serverUrl?.trim()?.toHttpUrlOrNull()

        if (server == null || !request.url.hasSameOrigin(server)) {
            if (request.header(AUTHORIZATION_HEADER) == null) return chain.proceed(request)
            return chain.proceed(request.newBuilder().removeHeader(AUTHORIZATION_HEADER).build())
        }
        if (token == null || request.header(AUTHORIZATION_HEADER) != null) {
            return chain.proceed(request)
        }
        return chain.proceed(request.newBuilder().header(AUTHORIZATION_HEADER, bearer(token)).build())
    }

    private fun HttpUrl.hasSameOrigin(other: HttpUrl) =
        scheme == other.scheme && host == other.host && port == other.port

    companion object {
        const val AUTHORIZATION_HEADER = "Authorization"
        fun bearer(token: String) = "Bearer $token"
    }
}
