package com.jagapathi.immichtv.network

import com.jagapathi.immichtv.model.ImmichCredentials
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.io.BufferedReader
import java.io.InputStream
import java.io.InputStreamReader
import java.net.ServerSocket
import kotlin.concurrent.thread

class AuthInterceptorTest {

    private val config = object : ImmichApiConfig {
        override var baseUrl: String? = "https://photos.example.com"
        override var accessToken: String? = "secret"
    }

    /** Sends a request through the interceptor and returns the Authorization header that would go out. */
    private fun sentAuthHeader(url: String, existingHeader: String? = null): String? {
        var sent: Request? = null
        val client = OkHttpClient.Builder()
            .addInterceptor(AuthInterceptor(config))
            .addInterceptor { chain ->
                sent = chain.request()
                Response.Builder()
                    .request(chain.request())
                    .protocol(Protocol.HTTP_1_1)
                    .code(200)
                    .message("OK")
                    .body("".toResponseBody())
                    .build()
            }
            .build()
        val builder = Request.Builder().url(url)
        if (existingHeader != null) builder.header(AuthInterceptor.AUTHORIZATION_HEADER, existingHeader)
        client.newCall(builder.build()).execute().close()
        return sent!!.header(AuthInterceptor.AUTHORIZATION_HEADER)
    }

    @Test
    fun `adds the bearer token for the active server`() {
        assertEquals("Bearer secret", sentAuthHeader("https://photos.example.com/api/people/p1/thumbnail"))
    }

    @Test
    fun `never sends or preserves the token for other origins`() {
        assertNull(sentAuthHeader("https://evil.example.com/api/people/p1/thumbnail"))
        assertNull(sentAuthHeader("https://evil.example.com/api/people/p1/thumbnail", "Bearer secret"))
        assertNull(sentAuthHeader("http://photos.example.com/api/people/p1/thumbnail"))
        assertNull(sentAuthHeader("https://photos.example.com:8443/api/people/p1/thumbnail"))
    }

    @Test
    fun `does nothing when logged out`() {
        config.baseUrl = null
        config.accessToken = null
        assertNull(sentAuthHeader("https://photos.example.com/api/people/p1/thumbnail"))
    }

    @Test
    fun `uses atomic credentials snapshot so mismatched baseUrl and token are not mixed`() {
        val snapshotConfig = object : ImmichApiConfig {
            override val baseUrl = "https://other.example.com"
            override val accessToken = "wrong"
            override val credentials = ImmichCredentials("https://photos.example.com", "right")
        }
        var sent: Request? = null
        val client = OkHttpClient.Builder()
            .addInterceptor(AuthInterceptor(snapshotConfig))
            .addInterceptor { chain ->
                sent = chain.request()
                Response.Builder()
                    .request(chain.request())
                    .protocol(Protocol.HTTP_1_1)
                    .code(200)
                    .message("OK")
                    .body("".toResponseBody())
                    .build()
            }
            .build()
        client.newCall(Request.Builder().url("https://photos.example.com/api/assets/1").build()).execute().close()
        assertEquals("Bearer right", sent!!.header(AuthInterceptor.AUTHORIZATION_HEADER))

        client.newCall(Request.Builder().url("https://other.example.com/api/assets/1").build()).execute().close()
        assertNull(sent.header(AuthInterceptor.AUTHORIZATION_HEADER))
    }

    @Test
    fun `strips the token on cross-origin redirects`() {
        var targetHeader: String? = "not-called"
        var originHeader: String? = null
        ServerSocket(0).use { target ->
            ServerSocket(0).use { origin ->
                target.soTimeout = 5_000
                origin.soTimeout = 5_000
                val targetThread = thread {
                    target.accept().use { socket ->
                        targetHeader = readHeader(socket.getInputStream(), AuthInterceptor.AUTHORIZATION_HEADER)
                        socket.getOutputStream().write("HTTP/1.1 200 OK\r\nContent-Length: 0\r\n\r\n".toByteArray())
                    }
                }
                val originThread = thread {
                    origin.accept().use { socket ->
                        originHeader = readHeader(socket.getInputStream(), AuthInterceptor.AUTHORIZATION_HEADER)
                        val response = "HTTP/1.1 302 Found\r\n" +
                            "Location: http://127.0.0.1:${target.localPort}/stolen\r\n" +
                            "Content-Length: 0\r\n\r\n"
                        socket.getOutputStream().write(response.toByteArray())
                    }
                }
                config.baseUrl = "http://127.0.0.1:${origin.localPort}"
                val client = OkHttpClient.Builder()
                    .addNetworkInterceptor(AuthInterceptor(config))
                    .build()
                client.newCall(Request.Builder().url("http://127.0.0.1:${origin.localPort}/api/assets/1").build())
                    .execute().close()
                originThread.join(5_000)
                targetThread.join(5_000)
            }
        }
        assertEquals("Bearer secret", originHeader)
        assertNull(targetHeader)
    }

    @Test
    fun `updates cached origin and bearer header when credentials change`() {
        val interceptor = AuthInterceptor(config)
        var sent: Request? = null
        val client = OkHttpClient.Builder()
            .addInterceptor(interceptor)
            .addInterceptor { chain ->
                sent = chain.request()
                Response.Builder()
                    .request(chain.request())
                    .protocol(Protocol.HTTP_1_1)
                    .code(200)
                    .message("OK")
                    .body("".toResponseBody())
                    .build()
            }
            .build()

        client.newCall(Request.Builder().url("https://photos.example.com/a").build()).execute().close()
        assertEquals("Bearer secret", sent!!.header(AuthInterceptor.AUTHORIZATION_HEADER))

        config.baseUrl = "https://other.example.com"
        config.accessToken = "rotated"
        client.newCall(Request.Builder().url("https://photos.example.com/a").build()).execute().close()
        assertNull(sent.header(AuthInterceptor.AUTHORIZATION_HEADER))
        client.newCall(Request.Builder().url("https://other.example.com/a").build()).execute().close()
        assertEquals("Bearer rotated", sent.header(AuthInterceptor.AUTHORIZATION_HEADER))

        config.baseUrl = null
        config.accessToken = null
        client.newCall(Request.Builder().url("https://other.example.com/a").build()).execute().close()
        assertNull(sent.header(AuthInterceptor.AUTHORIZATION_HEADER))
    }

    @Test
    fun `sends x-api-key and custom headers on same origin and strips both on other origins`() {
        var activeCreds: ImmichCredentials? = ImmichCredentials(
            serverUrl = "https://photos.example.com",
            accessToken = "api-key-123",
            authMethod = com.jagapathi.immichtv.model.AuthMethod.ApiKey,
            customHeaders = listOf(
                com.jagapathi.immichtv.model.CustomHeader("CF-Access-Client-Id", "cid"),
                com.jagapathi.immichtv.model.CustomHeader("CF-Access-Client-Secret", "csec")
            )
        )
        val apiKeyConfig = object : ImmichApiConfig {
            override val baseUrl: String? get() = activeCreds?.serverUrl
            override val accessToken: String? get() = activeCreds?.accessToken
            override val credentials: ImmichCredentials? get() = activeCreds
        }
        val interceptor = AuthInterceptor(apiKeyConfig)
        var sent: Request? = null
        val client = OkHttpClient.Builder()
            .addInterceptor(interceptor)
            .addInterceptor { chain ->
                sent = chain.request()
                Response.Builder()
                    .request(chain.request())
                    .protocol(Protocol.HTTP_1_1)
                    .code(200)
                    .message("OK")
                    .body("".toResponseBody())
                    .build()
            }
            .build()

        client.newCall(Request.Builder().url("https://photos.example.com/api/assets/1").build()).execute().close()
        assertNull(sent!!.header(AuthInterceptor.AUTHORIZATION_HEADER))
        assertEquals("api-key-123", sent.header(AuthInterceptor.API_KEY_HEADER))
        assertEquals("cid", sent.header("CF-Access-Client-Id"))
        assertEquals("csec", sent.header("CF-Access-Client-Secret"))

        // Cross-origin request carrying pre-set sensitive headers must have them stripped.
        client.newCall(
            Request.Builder()
                .url("https://other.example.com/leak")
                .header(AuthInterceptor.API_KEY_HEADER, "api-key-123")
                .header("CF-Access-Client-Secret", "csec")
                .build()
        ).execute().close()
        assertNull(sent.header(AuthInterceptor.API_KEY_HEADER))
        assertNull(sent.header("CF-Access-Client-Secret"))

        // Even after logging out, previously attached custom header names are still stripped on redirects.
        activeCreds = null
        client.newCall(
            Request.Builder()
                .url("https://other.example.com/after-logout")
                .header("CF-Access-Client-Secret", "csec")
                .build()
        ).execute().close()
        assertNull(sent.header("CF-Access-Client-Secret"))
    }

    @Test
    fun `strips x-api-key and custom headers on cross-origin HTTP redirects`() {
        var targetApiKey: String? = "not-called"
        var targetCustom: String? = "not-called"
        var originApiKey: String? = null
        var originCustom: String? = null
        ServerSocket(0).use { target ->
            ServerSocket(0).use { origin ->
                target.soTimeout = 5_000
                origin.soTimeout = 5_000
                val targetThread = thread {
                    target.accept().use { socket ->
                        val headers = readAllHeaders(socket.getInputStream())
                        targetApiKey = headers[AuthInterceptor.API_KEY_HEADER.lowercase()]
                        targetCustom = headers["cf-access-client-secret"]
                        socket.getOutputStream().write("HTTP/1.1 200 OK\r\nContent-Length: 0\r\n\r\n".toByteArray())
                    }
                }
                val originThread = thread {
                    origin.accept().use { socket ->
                        val headers = readAllHeaders(socket.getInputStream())
                        originApiKey = headers[AuthInterceptor.API_KEY_HEADER.lowercase()]
                        originCustom = headers["cf-access-client-secret"]
                        val response = "HTTP/1.1 302 Found\r\n" +
                            "Location: http://127.0.0.1:${target.localPort}/stolen\r\n" +
                            "Content-Length: 0\r\n\r\n"
                        socket.getOutputStream().write(response.toByteArray())
                    }
                }
                val redirectConfig = object : ImmichApiConfig {
                    override val baseUrl = "http://127.0.0.1:${origin.localPort}"
                    override val accessToken = "secret-key"
                    override val credentials = ImmichCredentials(
                        serverUrl = baseUrl,
                        accessToken = accessToken,
                        authMethod = com.jagapathi.immichtv.model.AuthMethod.ApiKey,
                        customHeaders = listOf(
                            com.jagapathi.immichtv.model.CustomHeader("CF-Access-Client-Secret", "proxy-sec")
                        )
                    )
                }
                val client = OkHttpClient.Builder()
                    .addNetworkInterceptor(AuthInterceptor(redirectConfig))
                    .build()
                client.newCall(Request.Builder().url("http://127.0.0.1:${origin.localPort}/api/assets/1").build())
                    .execute().close()
                originThread.join(5_000)
                targetThread.join(5_000)
            }
        }
        assertEquals("secret-key", originApiKey)
        assertEquals("proxy-sec", originCustom)
        assertNull(targetApiKey)
        assertNull(targetCustom)
    }

    @Test
    fun `removes deleted custom headers and updates rotated values on same-origin redirect`() {
        var activeCreds: ImmichCredentials? = ImmichCredentials(
            serverUrl = "https://photos.example.com",
            accessToken = "tok-1",
            authMethod = com.jagapathi.immichtv.model.AuthMethod.ApiKey,
            customHeaders = listOf(
                com.jagapathi.immichtv.model.CustomHeader("X-Proxy-A", "old-a"),
                com.jagapathi.immichtv.model.CustomHeader("X-Proxy-B", "old-b")
            )
        )
        val rotatingConfig = object : ImmichApiConfig {
            override val baseUrl: String? get() = activeCreds?.serverUrl
            override val accessToken: String? get() = activeCreds?.accessToken
            override val credentials: ImmichCredentials? get() = activeCreds
        }
        val interceptor = AuthInterceptor(rotatingConfig)
        var sent: Request? = null
        val client = OkHttpClient.Builder()
            .addInterceptor(interceptor)
            .addInterceptor { chain ->
                sent = chain.request()
                Response.Builder()
                    .request(chain.request())
                    .protocol(Protocol.HTTP_1_1)
                    .code(200)
                    .message("OK")
                    .body("".toResponseBody())
                    .build()
            }
            .build()

        // First request learns X-Proxy-A and X-Proxy-B.
        client.newCall(Request.Builder().url("https://photos.example.com/api/assets/1").build()).execute().close()
        assertEquals("old-a", sent!!.header("X-Proxy-A"))
        assertEquals("old-b", sent.header("X-Proxy-B"))

        // User rotates X-Proxy-A and deletes X-Proxy-B.
        activeCreds = activeCreds!!.copy(
            customHeaders = listOf(com.jagapathi.immichtv.model.CustomHeader("X-Proxy-A", "new-a"))
        )

        // Simulate OkHttp carrying previous headers across a same-origin redirect hop.
        client.newCall(
            Request.Builder()
                .url("https://photos.example.com/api/assets/1/redirected")
                .header("X-Proxy-A", "old-a")
                .header("X-Proxy-B", "old-b")
                .build()
        ).execute().close()
        assertEquals("new-a", sent.header("X-Proxy-A"))
        assertNull(sent.header("X-Proxy-B"))
    }

    @Test
    fun `updates rotated auth token and swaps auth scheme on same-origin redirect`() {
        var activeCreds: ImmichCredentials? = ImmichCredentials(
            serverUrl = "https://photos.example.com",
            accessToken = "old-bearer",
            authMethod = com.jagapathi.immichtv.model.AuthMethod.SessionToken
        )
        val rotatingConfig = object : ImmichApiConfig {
            override val baseUrl: String? get() = activeCreds?.serverUrl
            override val accessToken: String? get() = activeCreds?.accessToken
            override val credentials: ImmichCredentials? get() = activeCreds
        }
        val interceptor = AuthInterceptor(rotatingConfig)
        var sent: Request? = null
        val client = OkHttpClient.Builder()
            .addInterceptor(interceptor)
            .addInterceptor { chain ->
                sent = chain.request()
                Response.Builder()
                    .request(chain.request())
                    .protocol(Protocol.HTTP_1_1)
                    .code(200)
                    .message("OK")
                    .body("".toResponseBody())
                    .build()
            }
            .build()

        // Simulate same-origin redirect after rotating SessionToken -> ApiKey.
        activeCreds = ImmichCredentials(
            serverUrl = "https://photos.example.com",
            accessToken = "new-api-key",
            authMethod = com.jagapathi.immichtv.model.AuthMethod.ApiKey
        )
        client.newCall(
            Request.Builder()
                .url("https://photos.example.com/api/assets/1/redirected")
                .header(AuthInterceptor.AUTHORIZATION_HEADER, "Bearer old-bearer")
                .build()
        ).execute().close()
        assertNull(sent!!.header(AuthInterceptor.AUTHORIZATION_HEADER))
        assertEquals("new-api-key", sent.header(AuthInterceptor.API_KEY_HEADER))

        // Simulate same-origin redirect after switching ApiKey -> new SessionToken.
        activeCreds = ImmichCredentials(
            serverUrl = "https://photos.example.com",
            accessToken = "fresh-bearer",
            authMethod = com.jagapathi.immichtv.model.AuthMethod.SessionToken
        )
        client.newCall(
            Request.Builder()
                .url("https://photos.example.com/api/assets/1/redirected-2")
                .header(AuthInterceptor.API_KEY_HEADER, "new-api-key")
                .build()
        ).execute().close()
        assertNull(sent.header(AuthInterceptor.API_KEY_HEADER))
        assertEquals("Bearer fresh-bearer", sent.header(AuthInterceptor.AUTHORIZATION_HEADER))
    }

    private fun readHeader(stream: InputStream, name: String): String? =
        readAllHeaders(stream)[name.lowercase()]

    private fun readAllHeaders(stream: InputStream): Map<String, String> {
        val reader = BufferedReader(InputStreamReader(stream))
        val found = mutableMapOf<String, String>()
        while (true) {
            val line = reader.readLine() ?: break
            if (line.isEmpty()) break
            val sep = line.indexOf(':')
            if (sep > 0) {
                found[line.substring(0, sep).trim().lowercase()] = line.substring(sep + 1).trim()
            }
        }
        return found
    }
}
