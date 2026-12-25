package com.jagapathi.immichtv.network

import com.jagapathi.immichtv.model.AuthMethod
import com.jagapathi.immichtv.model.CustomHeader
import com.jagapathi.immichtv.util.MonotonicClock
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.InetAddress
import java.util.Locale
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference

class PairingServerTest {

    private val client = OkHttpClient()

    private fun startLoopback(
        prefillServerUrl: String = "https://photos.example.com",
        defaultAuthMethod: AuthMethod = AuthMethod.SessionToken,
        clock: MonotonicClock = MonotonicClock { System.nanoTime() / 1_000_000L },
        ttlMillis: Long = 60_000L,
        onLockedOut: () -> Unit = {},
        onSubmitted: (PairingSubmission) -> Unit = {}
    ): PairingSession = LocalPairingServerFactory(
        bindAddress = InetAddress.getByName("127.0.0.1"),
        hostProvider = { "127.0.0.1" },
        clock = clock,
        ttlMillis = ttlMillis
    ).start(prefillServerUrl, defaultAuthMethod, onSubmitted, onLockedOut)

    @Test
    fun `serves pairing HTML for valid QR token and manual root, rejects invalid token`() {
        startLoopback(prefillServerUrl = "https://immich.example.com/?\"<script>").use { session ->
            client.newCall(Request.Builder().url(session.info.qrUrl).get().build()).execute().use { res ->
                assertEquals(200, res.code)
                assertEquals("DENY", res.header("X-Frame-Options"))
                assertTrue(res.header("Cache-Control").orEmpty().contains("no-store"))
                val body = res.body.string()
                assertTrue(body.contains("ImmichTV"))
                assertTrue(body.contains("novalidate"))
                // Prefilled URL must be HTML-escaped to prevent XSS.
                assertTrue(body.contains("&lt;script&gt;"))
            }

            client.newCall(Request.Builder().url(session.info.manualUrl + "/").get().build()).execute().use { res ->
                assertEquals(200, res.code)
                assertTrue(res.body.string().contains("6-digit code"))
            }

            client.newCall(Request.Builder().url(session.info.manualUrl + "/pair/wrong-token").get().build())
                .execute().use { res ->
                    assertEquals(403, res.code)
                }
        }
    }

    @Test
    fun `accepts single valid API key submission with custom headers and rejects replay`() {
        val received = AtomicReference<PairingSubmission?>()
        val submitCount = AtomicInteger(0)
        val firstSubmitted = CountDownLatch(1)
        val allowClose = CountDownLatch(1)
        startLoopback(defaultAuthMethod = AuthMethod.ApiKey) { submission ->
            submitCount.incrementAndGet()
            received.set(submission)
            firstSubmitted.countDown()
            // Hold close() briefly so a replayed POST hits the server while still open and gets 410.
            allowClose.await(2, TimeUnit.SECONDS)
        }.use { session ->
            val token = session.info.qrUrl.substringAfter("/pair/")
            val payload = """
                {
                  "token": "$token",
                  "serverUrl": "https://photos.example.com/",
                  "authMethod": "api_key",
                  "apiKey": "my-secret-api-key",
                  "customHeaders": [
                    {"name": "CF-Access-Client-Id", "value": "cid-1"},
                    {"name": "CF-Access-Client-Secret", "value": "csec-2"}
                  ]
                }
            """.trimIndent()
            val postUrl = "${session.info.manualUrl}/api/pair"

            client.newCall(
                Request.Builder().url(postUrl)
                    .header("Origin", session.info.manualUrl)
                    .post(payload.toRequestBody("application/json".toMediaType()))
                    .build()
            ).execute().use { res ->
                assertEquals(200, res.code)
                assertTrue(res.body.string().contains("\"ok\":true"))
            }

            assertTrue(firstSubmitted.await(3, TimeUnit.SECONDS))

            // Replay while session is already consumed must be rejected with 410 Gone.
            client.newCall(
                Request.Builder().url(postUrl)
                    .post(payload.toRequestBody("application/json".toMediaType()))
                    .build()
            ).execute().use { res ->
                assertEquals(410, res.code)
            }
            allowClose.countDown()

            assertEquals(1, submitCount.get())
            val sub = received.get()
            assertNotNull(sub)
            assertEquals("https://photos.example.com", sub!!.serverUrl)
            assertEquals(AuthMethod.ApiKey, sub.authMethod)
            assertEquals("my-secret-api-key", sub.apiKey)
            assertEquals(
                listOf(
                    CustomHeader("CF-Access-Client-Id", "cid-1"),
                    CustomHeader("CF-Access-Client-Secret", "csec-2")
                ),
                sub.customHeaders
            )
        }
    }

    @Test
    fun `accepts 6-digit manual code under non-Latin locale and triggers lockout callback after 5 invalid attempts`() {
        val previousLocale = Locale.getDefault()
        try {
            Locale.setDefault(Locale.forLanguageTag("ar-EG"))
            val received = AtomicReference<PairingSubmission?>()
            val latch = CountDownLatch(1)
            startLoopback { submission ->
                received.set(submission)
                latch.countDown()
            }.use { session ->
                assertTrue(
                    "Short code must be 6 ASCII digits even in Arabic locale, got ${session.info.shortCode}",
                    session.info.shortCode.length == 6 && session.info.shortCode.all { it in '0'..'9' }
                )
                val postUrl = "${session.info.manualUrl}/api/pair"
                val payload = """
                    {
                      "code": "${session.info.shortCode}",
                      "serverUrl": "http://192.168.1.10:2283",
                      "authMethod": "password",
                      "email": "user@example.com",
                      "password": "s3cr3t"
                    }
                """.trimIndent()
                client.newCall(
                    Request.Builder().url(postUrl)
                        .post(payload.toRequestBody("application/json".toMediaType()))
                        .build()
                ).execute().use { res ->
                    assertEquals(200, res.code)
                }
                assertTrue(latch.await(3, TimeUnit.SECONDS))
                assertEquals(AuthMethod.SessionToken, received.get()?.authMethod)
                assertEquals("user@example.com", received.get()?.email)
                assertEquals("s3cr3t", received.get()?.password)
            }
        } finally {
            Locale.setDefault(previousLocale)
        }

        // Rate limiting after 5 wrong codes invokes onLockedOut and returns 429.
        val lockedOut = CountDownLatch(1)
        startLoopback(onLockedOut = { lockedOut.countDown() }).use { session ->
            val postUrl = "${session.info.manualUrl}/api/pair"
            val badPayload = """{"code":"000000","serverUrl":"https://a.example","email":"a@b.c","password":"p"}"""
            val wrongCode = if (session.info.shortCode == "000000") "111111" else "000000"
            val body = badPayload.replace("000000", wrongCode)
            for (attempt in 1..4) {
                client.newCall(
                    Request.Builder().url(postUrl).post(body.toRequestBody("application/json".toMediaType())).build()
                ).execute().use { res ->
                    assertEquals("Attempt $attempt should be 403", 403, res.code)
                }
            }
            client.newCall(
                Request.Builder().url(postUrl).post(body.toRequestBody("application/json".toMediaType())).build()
            ).execute().use { res ->
                assertEquals(429, res.code)
            }
            assertTrue("Expected onLockedOut callback after 5 failed attempts", lockedOut.await(3, TimeUnit.SECONDS))
        }
    }

    @Test
    fun `enforces Content-Type, Origin, API key format, custom header rules, body limit, and monotonic TTL`() {
        var now = 10_000L
        startLoopback(clock = MonotonicClock { now }, ttlMillis = 5_000L).use { session ->
            val postUrl = "${session.info.manualUrl}/api/pair"
            val token = session.info.qrUrl.substringAfter("/pair/")

            // Cross-origin POST rejected with 403.
            val validBody = """{"token":"$token","serverUrl":"https://photos.example.com","authMethod":"api_key","apiKey":"ok-key"}"""
            client.newCall(
                Request.Builder().url(postUrl)
                    .header("Origin", "https://evil.example")
                    .post(validBody.toRequestBody("application/json".toMediaType()))
                    .build()
            ).execute().use { res ->
                assertEquals(403, res.code)
            }

            // Non-JSON Content-Type rejected with 415.
            client.newCall(
                Request.Builder().url(postUrl)
                    .post(validBody.toRequestBody("text/plain".toMediaType()))
                    .build()
            ).execute().use { res ->
                assertEquals(415, res.code)
            }

            // Invalid control char in API key rejected with 400 (never reaches OkHttp/Ktor).
            val badApiKey = """{"token":"$token","serverUrl":"https://photos.example.com","authMethod":"api_key","apiKey":"bad\u0007key"}"""
            client.newCall(
                Request.Builder().url(postUrl)
                    .post(badApiKey.toRequestBody("application/json".toMediaType()))
                    .build()
            ).execute().use { res ->
                assertEquals(400, res.code)
            }

            // Reserved custom header rejected with 400.
            val reserved = """
                {
                  "token": "$token",
                  "serverUrl": "https://photos.example.com",
                  "authMethod": "api_key",
                  "apiKey": "k",
                  "customHeaders": [{"name": "Authorization", "value": "Bearer bad"}]
                }
            """.trimIndent()
            client.newCall(
                Request.Builder().url(postUrl).post(reserved.toRequestBody("application/json".toMediaType())).build()
            ).execute().use { res ->
                assertEquals(400, res.code)
            }

            // Oversized payload (> 16KB) rejected with 413.
            val huge = "x".repeat(20_000)
            client.newCall(
                Request.Builder().url(postUrl).post(huge.toRequestBody("application/json".toMediaType())).build()
            ).execute().use { res ->
                assertEquals(413, res.code)
            }

            // Expired session rejected with 410.
            now = 20_000L
            client.newCall(Request.Builder().url(session.info.qrUrl).get().build()).execute().use { res ->
                assertEquals(410, res.code)
            }
        }
    }

    @Test
    fun `rejects CR-flood request line without wedging worker threads and rejects overflow connections`() {
        startLoopback().use { session ->
            val port = session.info.manualUrl.substringAfterLast(':').toInt()

            // Stream more than MAX_REQUEST_LINE_BYTES (2048) of '\r' without '\n' -> server must drop quickly.
            java.net.Socket("127.0.0.1", port).use { flood ->
                flood.soTimeout = 2_000
                val out = flood.getOutputStream()
                out.write(ByteArray(3_000) { '\r'.code.toByte() })
                out.flush()
                assertEquals(-1, flood.getInputStream().read())
            }

            // Server must remain responsive after CR flood.
            client.newCall(Request.Builder().url(session.info.qrUrl).get().build()).execute().use { res ->
                assertEquals(200, res.code)
            }

            // Hold all 4 workers busy with slow sockets; a 5th connection must be rejected immediately
            // (EOF on read) rather than queued unboundedly.
            val stalled = List(4) {
                java.net.Socket("127.0.0.1", port).apply {
                    getOutputStream().write("GET ".toByteArray())
                    getOutputStream().flush()
                }
            }
            try {
                // Give acceptLoop a brief moment to hand the 4 stalled sockets to all 4 workers.
                Thread.sleep(100)
                java.net.Socket("127.0.0.1", port).use { overflow ->
                    overflow.soTimeout = 2_000
                    assertEquals(-1, overflow.getInputStream().read())
                }
            } finally {
                // Closing session must also forcibly close stalled active sockets immediately.
                session.close()
                for (s in stalled) {
                    try {
                        s.close()
                    } catch (_: Exception) {
                    }
                }
            }
        }
    }
}
