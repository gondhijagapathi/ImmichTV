package com.jagapathi.immichtv.network

import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.Interceptor
import okhttp3.Response

/**
 * Installed as a network interceptor so each HTTP hop — including redirects — is checked against
 * the active profile's origin. Adds the API key for the active server and strips any carried-over
 * key from requests to other origins, since OkHttp only strips standard auth headers on redirect.
 */
class ApiKeyInterceptor(private val config: ImmichApiConfig) : Interceptor {
    override fun intercept(chain: Interceptor.Chain): Response {
        val request = chain.request()
        val apiKey = config.apiKey
        val server = config.baseUrl?.trim()?.toHttpUrlOrNull()

        if (server == null || !request.url.hasSameOrigin(server)) {
            if (request.header(API_KEY_HEADER) == null) return chain.proceed(request)
            return chain.proceed(request.newBuilder().removeHeader(API_KEY_HEADER).build())
        }
        if (apiKey == null || request.header(API_KEY_HEADER) != null) {
            return chain.proceed(request)
        }
        return chain.proceed(request.newBuilder().header(API_KEY_HEADER, apiKey).build())
    }

    private fun HttpUrl.hasSameOrigin(other: HttpUrl) =
        scheme == other.scheme && host == other.host && port == other.port

    companion object {
        const val API_KEY_HEADER = "x-api-key"
    }
}
