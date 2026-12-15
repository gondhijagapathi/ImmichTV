package com.jagapathi.immichtv.network

import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.ServerSocket
import kotlin.concurrent.thread

class ApiKeyInterceptorTest {

    private val config = object : ImmichApiConfig {
        override var baseUrl: String? = "https://photos.example.com"
        override var apiKey: String? = "secret"
    }

    /** Sends a request through the interceptor and returns the API key header that would go out. */
    private fun sentApiKey(url: String): String? {
        var sent: Request? = null
        val client = OkHttpClient.Builder()
            .addInterceptor(ApiKeyInterceptor(config))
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
        client.newCall(Request.Builder().url(url).build()).execute().close()
        return sent!!.header(ApiKeyInterceptor.API_KEY_HEADER)
    }

    @Test
    fun `adds the key for the active server`() {
        assertEquals("secret", sentApiKey("https://photos.example.com/api/people/p1/thumbnail"))
    }

    @Test
    fun `never sends the key to other origins`() {
        assertNull(sentApiKey("https://evil.example.com/api/people/p1/thumbnail"))
        assertNull(sentApiKey("http://photos.example.com/api/people/p1/thumbnail"))
        assertNull(sentApiKey("https://photos.example.com:8443/api/people/p1/thumbnail"))
    }

    @Test
    fun `does nothing when logged out`() {
        config.baseUrl = null
        config.apiKey = null
        assertNull(sentApiKey("https://photos.example.com/api/people/p1/thumbnail"))
    }

    @Test
    fun `strips a carried-over key on cross-origin requests and redirects`() {
        var targetKey: String? = "not-called"
        var originKey: String? = null
        ServerSocket(0).use { target ->
            ServerSocket(0).use { origin ->
                target.soTimeout = 5_000
                origin.soTimeout = 5_000
                val targetThread = thread {
                    target.accept().use { socket ->
                        targetKey = readHeader(socket.getInputStream(), ApiKeyInterceptor.API_KEY_HEADER)
                        socket.getOutputStream().write("HTTP/1.1 200 OK\r\nContent-Length: 0\r\n\r\n".toByteArray())
                    }
                }
                val originThread = thread {
                    origin.accept().use { socket ->
                        originKey = readHeader(socket.getInputStream(), ApiKeyInterceptor.API_KEY_HEADER)
                        val response = "HTTP/1.1 302 Found\r\n" +
                            "Location: http://127.0.0.1:${target.localPort}/stolen\r\n" +
                            "Content-Length: 0\r\n\r\n"
                        socket.getOutputStream().write(response.toByteArray())
                    }
                }
                config.baseUrl = "http://127.0.0.1:${origin.localPort}"
                val client = OkHttpClient.Builder()
                    .addNetworkInterceptor(ApiKeyInterceptor(config))
                    .build()
                client.newCall(Request.Builder().url("http://127.0.0.1:${origin.localPort}/api/assets/1").build())
                    .execute().close()
                originThread.join(5_000)
                targetThread.join(5_000)
            }
        }
        assertEquals("secret", originKey)
        assertNull(targetKey)
    }

    private fun readHeader(stream: java.io.InputStream, name: String): String? {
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
