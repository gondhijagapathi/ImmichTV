package com.jagapathi.immichtv.network

import com.jagapathi.immichtv.model.AuthMethod
import com.jagapathi.immichtv.model.CustomHeader
import com.jagapathi.immichtv.model.ImmichCredentials
import com.jagapathi.immichtv.model.UserProfile
import com.jagapathi.immichtv.testing.FakeImmich
import com.jagapathi.immichtv.testing.respondJson
import com.jagapathi.immichtv.util.MonotonicClock
import io.ktor.http.HttpStatusCode
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ServerDiagnosticsTest {

    @Test
    fun `reports latency, server version, and authenticated API key user on healthy server`() = runBlocking {
        var now = 1_000L
        val apiKeyProfile = UserProfile(
            id = "p-api",
            name = "Asha",
            profilePictureUrl = null,
            credentials = ImmichCredentials(
                serverUrl = "https://immich.local",
                accessToken = "secret-key",
                authMethod = AuthMethod.ApiKey,
                customHeaders = listOf(CustomHeader("CF-Access-Client-Id", "cid"))
            )
        )
        val immich = FakeImmich(
            handler = { request ->
                assertEquals("cid", request.headers["CF-Access-Client-Id"])
                when (request.url.encodedPath) {
                    "/api/server/ping" -> {
                        now += 24L
                        respondJson("""{"res":"pong"}""")
                    }
                    "/api/server/version" -> respondJson("""{"major":2,"minor":3,"patch":1}""")
                    "/api/users/me" -> {
                        assertEquals("secret-key", request.headers[AuthInterceptor.API_KEY_HEADER])
                        respondJson("""{"id":"u1","name":"Asha","email":"asha@example.com"}""")
                    }
                    else -> respondJson("{}", HttpStatusCode.NotFound)
                }
            },
            initialProfiles = listOf(apiKeyProfile),
            initialActiveProfileId = apiKeyProfile.id
        )

        val runner = ServerDiagnosticsRunner(immich.apiService, MonotonicClock { now })
        val result = runner.run(apiKeyProfile)

        assertTrue(result.reachable)
        assertEquals(24L, result.latencyMs)
        assertEquals("v2.3.1", result.serverVersion)
        assertEquals("Asha", result.authenticatedUser)
        assertEquals(AuthMethod.ApiKey, result.authMethod)
        assertNull(result.errorMessage)
    }

    @Test
    fun `falls back to server about and distinguishes reachable server with expired auth`() = runBlocking {
        val immich = FakeImmich(
            handler = { request ->
                when (request.url.encodedPath) {
                    "/api/server/ping" -> respondJson("""{"res":"pong"}""")
                    "/api/server/version" -> respondJson("{}", HttpStatusCode.NotFound)
                    "/api/server/about" -> respondJson("""{"version":"v1.132.0"}""")
                    "/api/users/me" -> respondJson("""{"message":"Unauthorized"}""", HttpStatusCode.Unauthorized)
                    else -> respondJson("{}", HttpStatusCode.NotFound)
                }
            }
        )

        val runner = ServerDiagnosticsRunner(immich.apiService, MonotonicClock { 500L })
        val result = runner.run(immich.profile)

        assertTrue(result.reachable)
        assertEquals("v1.132.0", result.serverVersion)
        assertNull(result.authenticatedUser)
        assertNotNull(result.errorMessage)
    }

    @Test
    fun `reports unreachable when ping fails`() = runBlocking {
        val immich = FakeImmich(
            handler = { respondJson("{}", HttpStatusCode.BadGateway) }
        )

        val runner = ServerDiagnosticsRunner(immich.apiService, MonotonicClock { 500L })
        val result = runner.run(immich.profile)

        assertFalse(result.reachable)
        assertNotNull(result.errorMessage)
    }
}
