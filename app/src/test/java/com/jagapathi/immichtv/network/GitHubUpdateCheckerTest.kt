package com.jagapathi.immichtv.network

import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class GitHubUpdateCheckerTest {

    @Test
    fun `AppVersion compares major, minor, patch, and prerelease correctly`() {
        assertEquals(0, AppVersion.parse("2.1")!!.compareTo(AppVersion.parse("v2.1.0")!!))
        assertTrue(AppVersion.parse("v2.2")!! > AppVersion.parse("2.1")!!)
        assertTrue(AppVersion.parse("2.1.1")!! > AppVersion.parse("2.1.0")!!)
        assertTrue(AppVersion.parse("v2.2.0")!! > AppVersion.parse("v2.2.0-beta.1")!!)
        assertTrue(AppVersion.parse("v2.2.0-beta.10")!! > AppVersion.parse("v2.2.0-beta.2")!!)
        assertTrue(AppVersion.parse("v2.2.0-rc.1")!! > AppVersion.parse("v2.2.0-beta.99")!!)
        assertTrue(AppVersion.parse("v10.0")!! > AppVersion.parse("v2.99")!!)
        assertNull(AppVersion.parse(""))
        assertNull(AppVersion.parse("not-a-version"))
    }

    @Test
    fun `reports UpdateAvailable with sanitized URL when newer release exists`() = kotlinx.coroutines.runBlocking {
        var sentRequest: Request? = null
        val client = OkHttpClient.Builder()
            .addInterceptor { chain ->
                sentRequest = chain.request()
                Response.Builder()
                    .request(chain.request())
                    .protocol(Protocol.HTTP_1_1)
                    .code(200)
                    .message("OK")
                    .body(
                        """
                        {
                          "tag_name": "v2.3.0",
                          "html_url": "https://github.com/gondhijagapathi/ImmichTV/releases/tag/v2.3.0",
                          "body": "- Added QR phone pairing\n- Added API key auth"
                        }
                        """.trimIndent().toResponseBody()
                    )
                    .build()
            }
            .build()

        val checker = GitHubUpdateChecker(client)
        val result = checker.checkForUpdate("2.1")

        assertTrue(result is UpdateCheckResult.UpdateAvailable)
        val available = result as UpdateCheckResult.UpdateAvailable
        assertEquals("v2.3.0", available.latestTag)
        assertEquals("https://github.com/gondhijagapathi/ImmichTV/releases/tag/v2.3.0", available.releaseUrl)
        assertTrue(available.releaseNotes.orEmpty().contains("QR phone pairing"))
        // Must never leak Immich credentials to GitHub.
        assertNull(sentRequest?.header("Authorization"))
        assertNull(sentRequest?.header("x-api-key"))
    }

    @Test
    fun `falls back to official releases URL if html_url points elsewhere or uses path traversal`() = kotlinx.coroutines.runBlocking {
        for (maliciousUrl in listOf(
            "https://evil.example/apk",
            "https://github.com/gondhijagapathi/ImmichTV/releases/../../attacker/repo/releases/tag/v3.0"
        )) {
            val client = OkHttpClient.Builder()
                .addInterceptor { chain ->
                    Response.Builder()
                        .request(chain.request())
                        .protocol(Protocol.HTTP_1_1)
                        .code(200)
                        .message("OK")
                        .body("""{"tag_name":"v3.0","html_url":"$maliciousUrl"}""".toResponseBody())
                        .build()
                }
                .build()

            val result = GitHubUpdateChecker(client).checkForUpdate("2.1") as UpdateCheckResult.UpdateAvailable
            assertEquals("Expected fallback URL for $maliciousUrl", GitHubUpdateChecker.FALLBACK_RELEASES_URL, result.releaseUrl)
        }
    }

    @Test
    fun `reports UpToDate when current version matches or exceeds latest release`() = kotlinx.coroutines.runBlocking {
        val client = OkHttpClient.Builder()
            .addInterceptor { chain ->
                Response.Builder()
                    .request(chain.request())
                    .protocol(Protocol.HTTP_1_1)
                    .code(200)
                    .message("OK")
                    .body("""{"tag_name":"v2.1.0","html_url":"https://github.com/gondhijagapathi/ImmichTV/releases/tag/v2.1.0"}""".toResponseBody())
                    .build()
            }
            .build()

        val result = GitHubUpdateChecker(client).checkForUpdate("2.1")
        assertEquals(UpdateCheckResult.UpToDate("2.1"), result)
    }

    @Test
    fun `reports Error on HTTP 404 or 500 responses from GitHub`() = kotlinx.coroutines.runBlocking {
        for (status in listOf(404, 500)) {
            val client = OkHttpClient.Builder()
                .addInterceptor { chain ->
                    Response.Builder()
                        .request(chain.request())
                        .protocol(Protocol.HTTP_1_1)
                        .code(status)
                        .message("Error")
                        .body("""{"message":"Failed"}""".toResponseBody())
                        .build()
                }
                .build()

            val result = GitHubUpdateChecker(client).checkForUpdate("2.1")
            assertTrue("Expected Error for HTTP $status", result is UpdateCheckResult.Error)
        }
    }
}
