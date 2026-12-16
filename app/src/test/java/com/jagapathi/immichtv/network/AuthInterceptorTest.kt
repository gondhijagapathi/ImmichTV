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

    private fun readHeader(stream: InputStream, name: String): String? {
        val reader = BufferedReader(InputStreamReader(stream))
        var found: String? = null
        while (true) {
            val line = reader.readLine() ?: break
            if (line.isEmpty()) break
            val sep = line.indexOf(':')
            if (sep > 0 && line.substring(0, sep).equals(name, ignoreCase = true)) {
                found = line.substring(sep + 1).trim()
            }
        }
        return found
    }
}
