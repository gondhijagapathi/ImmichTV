package com.jagapathi.immichtv.network

import android.util.Log
import com.jagapathi.immichtv.model.AuthMethod
import com.jagapathi.immichtv.model.CustomHeader
import com.jagapathi.immichtv.util.MonotonicClock
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.io.OutputStream
import java.net.Inet4Address
import java.net.InetAddress
import java.net.NetworkInterface
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketException
import java.net.SocketTimeoutException
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.SynchronousQueue
import java.util.concurrent.ThreadFactory
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

/** Thrown when the TV has no active LAN IPv4 address for phone pairing. */
class NoLocalNetworkException : Exception("No local LAN IPv4 address found")

/** Credentials submitted by the user's phone browser during local QR pairing. */
data class PairingSubmission(
    val serverUrl: String,
    val authMethod: AuthMethod,
    val email: String = "",
    val password: String = "",
    val apiKey: String = "",
    val customHeaders: List<CustomHeader> = emptyList()
)

/** Public info displayed on the TV screen while waiting for the phone to submit credentials. */
data class PairingSessionInfo(
    val qrUrl: String,
    val manualUrl: String,
    val shortCode: String,
    val expiresAtElapsedMillis: Long
)

interface PairingSession : AutoCloseable {
    val info: PairingSessionInfo
}

interface PairingServerFactory {
    fun start(
        prefillServerUrl: String,
        defaultAuthMethod: AuthMethod,
        onSubmitted: (PairingSubmission) -> Unit,
        onLockedOut: () -> Unit = {}
    ): PairingSession
}

/**
 * Ephemeral local LAN HTTP/1.1 server that lets the user type their Immich server URL, credentials
 * (email/password or API key), and custom HTTP headers on their phone browser instead of with a TV
 * D-pad remote.
 *
 * Security invariants:
 * - Strictly LAN-local (zero third-party relay).
 * - Requires either a 192-bit random QR token or a rate-limited 6-digit manual pairing code
 *   (checked in constant time via [MessageDigest.isEqual]).
 * - Requires `application/json` `Content-Type` and rejects cross-origin `Origin` headers on POST.
 * - Single-use: stops accepting submissions as soon as one valid submission succeeds or TTL expires
 *   on a monotonic clock.
 * - Strict request-line, header, body size, concurrency, socket timeout, and total request deadline
 *   limits.
 */
class LocalPairingServerFactory(
    private val bindAddress: InetAddress = InetAddress.getByAddress(byteArrayOf(0, 0, 0, 0)),
    private val hostProvider: () -> String? = ::findLanIpv4Address,
    private val clock: MonotonicClock = MonotonicClock { System.nanoTime() / 1_000_000L },
    private val ttlMillis: Long = DEFAULT_TTL_MILLIS
) : PairingServerFactory {

    override fun start(
        prefillServerUrl: String,
        defaultAuthMethod: AuthMethod,
        onSubmitted: (PairingSubmission) -> Unit,
        onLockedOut: () -> Unit
    ): PairingSession {
        val host = hostProvider() ?: throw NoLocalNetworkException()
        return LocalPairingSession(
            bindAddress = bindAddress,
            advertisedHost = host,
            prefillServerUrl = prefillServerUrl,
            defaultAuthMethod = defaultAuthMethod,
            clock = clock,
            ttlMillis = ttlMillis,
            onSubmitted = onSubmitted,
            onLockedOut = onLockedOut
        )
    }

    companion object {
        const val DEFAULT_TTL_MILLIS = 5 * 60 * 1_000L

        /**
         * Returns the TV's preferred LAN IPv4 address, strongly preferring physical (non-VPN /
         * non-virtual) site-local interfaces over point-to-point/virtual interfaces.
         */
        fun findLanIpv4Address(): String? {
            val interfaces = try {
                NetworkInterface.getNetworkInterfaces()
            } catch (_: Exception) {
                return null
            } ?: return null

            var physicalNonSiteLocal: String? = null
            var virtualSiteLocal: String? = null
            var virtualNonSiteLocal: String? = null

            while (interfaces.hasMoreElements()) {
                val iface = interfaces.nextElement()
                val usable = try {
                    iface.isUp && !iface.isLoopback
                } catch (_: Exception) {
                    false
                }
                if (!usable) continue
                val isPhysical = try {
                    !iface.isPointToPoint && !iface.isVirtual
                } catch (_: Exception) {
                    true
                }
                val addresses = iface.inetAddresses
                while (addresses.hasMoreElements()) {
                    val addr = addresses.nextElement()
                    if (addr is Inet4Address && !addr.isLoopbackAddress && !addr.isLinkLocalAddress) {
                        val ip = addr.hostAddress ?: continue
                        if (isPhysical) {
                            if (addr.isSiteLocalAddress) return ip
                            if (physicalNonSiteLocal == null) physicalNonSiteLocal = ip
                        } else {
                            if (addr.isSiteLocalAddress && virtualSiteLocal == null) {
                                virtualSiteLocal = ip
                            } else if (!addr.isSiteLocalAddress && virtualNonSiteLocal == null) {
                                virtualNonSiteLocal = ip
                            }
                        }
                    }
                }
            }
            return physicalNonSiteLocal ?: virtualSiteLocal ?: virtualNonSiteLocal
        }
    }
}

internal class LocalPairingSession(
    bindAddress: InetAddress,
    advertisedHost: String,
    private val prefillServerUrl: String,
    private val defaultAuthMethod: AuthMethod,
    private val clock: MonotonicClock,
    ttlMillis: Long,
    private val onSubmitted: (PairingSubmission) -> Unit,
    private val onLockedOut: () -> Unit
) : PairingSession {

    private val random = SecureRandom()
    private val tokenBytes = ByteArray(24).also(random::nextBytes)
    private val token: String = Base64.getUrlEncoder().withoutPadding().encodeToString(tokenBytes)
    private val shortCode: String = String.format(Locale.US, "%06d", random.nextInt(1_000_000))
    private val expiresAtElapsedMillis: Long = clock.elapsedRealtimeMillis() + ttlMillis

    private val serverSocket = ServerSocket(0, 8, bindAddress)
    private val expectedOrigin: String = "http://$advertisedHost:${serverSocket.localPort}"
    private val consumed = AtomicBoolean(false)
    private val closed = AtomicBoolean(false)
    private val lockedOutNotified = AtomicBoolean(false)
    private val failedAuthAttempts = AtomicInteger(0)

    private val json = Json {
        ignoreUnknownKeys = true
        coerceInputValues = true
    }

    private val activeClients = ConcurrentHashMap.newKeySet<Socket>()

    private val workers = ThreadPoolExecutor(
        MAX_WORKERS,
        MAX_WORKERS,
        0L,
        TimeUnit.MILLISECONDS,
        SynchronousQueue(),
        ThreadFactory { runnable ->
            Thread(runnable, "ImmichTV-PairingWorker").apply { isDaemon = true }
        }
    )

    override val info: PairingSessionInfo = PairingSessionInfo(
        qrUrl = "$expectedOrigin/pair/$token",
        manualUrl = expectedOrigin,
        shortCode = shortCode,
        expiresAtElapsedMillis = expiresAtElapsedMillis
    )

    private val acceptThread = Thread(::acceptLoop, "ImmichTV-PairingAccept").apply {
        isDaemon = true
        start()
    }

    private fun acceptLoop() {
        while (!closed.get()) {
            val client = try {
                serverSocket.accept()
            } catch (_: SocketException) {
                break
            } catch (e: Exception) {
                if (!closed.get()) Log.w(TAG, "Pairing server accept error", e)
                break
            }
            activeClients.add(client)
            if (closed.get()) {
                activeClients.remove(client)
                try {
                    client.close()
                } catch (_: Exception) {
                }
                break
            }
            try {
                workers.execute { handleClient(client) }
            } catch (_: RejectedExecutionException) {
                activeClients.remove(client)
                try {
                    client.close()
                } catch (_: Exception) {
                }
            }
        }
    }

    private fun handleClient(socket: Socket) {
        try {
            socket.use { s ->
                try {
                val deadlineElapsedMillis = clock.elapsedRealtimeMillis() + REQUEST_DEADLINE_MS
                applyReadDeadline(s, deadlineElapsedMillis)
                val input = BufferedInputStream(s.getInputStream())
                val output = s.getOutputStream()

                val requestLine = readAsciiLine(s, input, MAX_REQUEST_LINE_BYTES, deadlineElapsedMillis) ?: return
                val parts = requestLine.split(' ')
                if (parts.size < 2) {
                    writeJson(output, 400, "Bad Request", """{"error":"Malformed request"}""")
                    return
                }
                val method = parts[0].uppercase(Locale.US)
                val rawTarget = parts[1].substringBefore('?')

                val headers = readHeaders(s, input, deadlineElapsedMillis)
                if (headers == null) {
                    writeJson(output, 431, "Request Header Fields Too Large", """{"error":"Headers too large"}""")
                    return
                }

                if (closed.get() || consumed.get() || isExpired()) {
                    writeJson(output, 410, "Gone", """{"error":"Pairing session has expired. Start again on your TV."}""")
                    close()
                    return
                }

                when {
                    method == "GET" && (rawTarget == "/" || rawTarget == "/index.html") -> {
                        val html = buildPairingHtml(
                            prefillServerUrl = prefillServerUrl,
                            defaultAuthMethod = defaultAuthMethod,
                            prefillToken = null
                        )
                        writeHtml(output, 200, "OK", html)
                    }
                    method == "GET" && rawTarget.startsWith("/pair/") -> {
                        val candidate = rawTarget.removePrefix("/pair/")
                        if (!constantTimeEquals(candidate, token)) {
                            writeJson(output, 403, "Forbidden", """{"error":"Invalid pairing link"}""")
                            return
                        }
                        val html = buildPairingHtml(
                            prefillServerUrl = prefillServerUrl,
                            defaultAuthMethod = defaultAuthMethod,
                            prefillToken = token
                        )
                        writeHtml(output, 200, "OK", html)
                    }
                    method == "POST" && rawTarget == "/api/pair" -> {
                        handleSubmit(s, input, output, headers, deadlineElapsedMillis)
                    }
                    else -> {
                        writeJson(output, 404, "Not Found", """{"error":"Not found"}""")
                    }
                }
                } catch (_: Exception) {
                    // Ignore transient client disconnects or read timeouts.
                }
            }
        } finally {
            activeClients.remove(socket)
        }
    }

    private fun handleSubmit(
        socket: Socket,
        input: BufferedInputStream,
        output: OutputStream,
        headers: Map<String, String>,
        deadlineElapsedMillis: Long
    ) {
        val origin = headers["origin"]
        if (origin != null && !origin.equals(expectedOrigin, ignoreCase = true)) {
            writeJson(output, 403, "Forbidden", """{"error":"Cross-origin pairing requests are not allowed."}""")
            return
        }

        val contentType = headers["content-type"]?.substringBefore(';')?.trim()?.lowercase(Locale.US)
        if (contentType != "application/json") {
            writeJson(output, 415, "Unsupported Media Type", """{"error":"Expected application/json content type."}""")
            return
        }

        val contentLength = headers["content-length"]?.toIntOrNull()
        if (contentLength == null || contentLength < 0) {
            writeJson(output, 400, "Bad Request", """{"error":"Missing Content-Length"}""")
            return
        }
        if (contentLength > MAX_BODY_BYTES) {
            writeJson(output, 413, "Payload Too Large", """{"error":"Submission is too large"}""")
            return
        }
        val bodyBytes = readExactBytes(socket, input, contentLength, deadlineElapsedMillis)
        if (bodyBytes == null) {
            writeJson(output, 400, "Bad Request", """{"error":"Incomplete request body"}""")
            return
        }

        val payload = try {
            json.decodeFromString<PairingPayloadDto>(bodyBytes.toString(Charsets.UTF_8))
        } catch (_: Exception) {
            writeJson(output, 400, "Bad Request", """{"error":"Invalid JSON payload"}""")
            return
        }

        val tokenMatches = !payload.token.isNullOrBlank() && constantTimeEquals(payload.token.trim(), token)
        val normalizedCode = payload.code.orEmpty().filter { it in '0'..'9' }
        val codeMatches = normalizedCode.length == 6 && constantTimeEquals(normalizedCode, shortCode)
        if (!tokenMatches && !codeMatches) {
            val attempts = failedAuthAttempts.incrementAndGet()
            if (attempts >= MAX_FAILED_CODE_ATTEMPTS) {
                writeJson(
                    output,
                    429,
                    "Too Many Requests",
                    """{"error":"Too many invalid codes. Restart pairing on your TV."}"""
                )
                if (lockedOutNotified.compareAndSet(false, true)) {
                    try {
                        onLockedOut()
                    } catch (_: Exception) {
                    }
                }
                close()
            } else {
                writeJson(
                    output,
                    403,
                    "Forbidden",
                    """{"error":"Invalid pairing code. Check the 6-digit code shown on your TV."}"""
                )
            }
            return
        }

        val normalizedUrl = normalizeServerUrl(payload.serverUrl.orEmpty())
        if (normalizedUrl == null) {
            writeJson(
                output,
                400,
                "Bad Request",
                """{"error":"Enter a valid server URL starting with http:// or https://"}"""
            )
            return
        }

        val authMethod = if (payload.authMethod.equals("api_key", ignoreCase = true)) {
            AuthMethod.ApiKey
        } else {
            AuthMethod.SessionToken
        }

        val email = payload.email.orEmpty().trim()
        val password = payload.password.orEmpty()
        val apiKey = payload.apiKey.orEmpty().trim()

        if (authMethod == AuthMethod.SessionToken) {
            if (email.isEmpty() || '@' !in email) {
                writeJson(output, 400, "Bad Request", """{"error":"Enter a valid email address."}""")
                return
            }
            if (password.isEmpty()) {
                writeJson(output, 400, "Bad Request", """{"error":"Enter your password."}""")
                return
            }
        } else if (apiKey.isEmpty()) {
            writeJson(output, 400, "Bad Request", """{"error":"Enter your Immich API key."}""")
            return
        } else if (!isValidHeaderValue(apiKey)) {
            writeJson(output, 400, "Bad Request", """{"error":"API key contains invalid characters."}""")
            return
        }

        val validatedHeaders = mutableListOf<CustomHeader>()
        val existingNames = mutableListOf<String>()
        for (raw in payload.customHeaders) {
            val name = raw.name.trim()
            val value = raw.value.trim()
            if (name.isEmpty() && value.isEmpty()) continue
            val error = validateCustomHeader(name, value, existingNames)
            if (error != null) {
                val message = when (error) {
                    CustomHeaderError.EmptyName -> "Every custom header needs a name."
                    CustomHeaderError.InvalidName -> "Invalid custom header name."
                    CustomHeaderError.ReservedName -> "That header name is reserved by ImmichTV."
                    CustomHeaderError.EmptyValue -> "Every custom header needs a value."
                    CustomHeaderError.InvalidValue -> "Custom header values must use printable ASCII characters."
                    CustomHeaderError.DuplicateName -> "Duplicate custom header name."
                    CustomHeaderError.TooManyHeaders -> "Too many custom headers (maximum $MAX_CUSTOM_HEADERS)."
                }
                writeJson(output, 400, "Bad Request", """{"error":"$message"}""")
                return
            }
            existingNames.add(name)
            validatedHeaders.add(CustomHeader(name = name, value = value))
        }

        if (closed.get() || isExpired() || !consumed.compareAndSet(false, true)) {
            writeJson(output, 410, "Gone", """{"error":"Pairing session has expired or already completed."}""")
            if (isExpired()) close()
            return
        }

        val submission = PairingSubmission(
            serverUrl = normalizedUrl,
            authMethod = authMethod,
            email = if (authMethod == AuthMethod.SessionToken) email else "",
            password = if (authMethod == AuthMethod.SessionToken) password else "",
            apiKey = if (authMethod == AuthMethod.ApiKey) apiKey else "",
            customHeaders = validatedHeaders
        )

        writeJson(output, 200, "OK", """{"ok":true}""")
        try {
            onSubmitted(submission)
        } catch (_: Exception) {
        }
        close()
    }

    override fun close() {
        if (!closed.compareAndSet(false, true)) return
        try {
            serverSocket.close()
        } catch (_: Exception) {
        }
        val clientsSnapshot = activeClients.toList()
        activeClients.clear()
        for (client in clientsSnapshot) {
            try {
                client.close()
            } catch (_: Exception) {
            }
        }
        workers.shutdownNow()
        acceptThread.interrupt()
    }

    private fun isExpired(): Boolean = clock.elapsedRealtimeMillis() > expiresAtElapsedMillis

    private fun applyReadDeadline(socket: Socket, deadlineElapsedMillis: Long) {
        val remaining = deadlineElapsedMillis - clock.elapsedRealtimeMillis()
        if (remaining <= 0L) throw SocketTimeoutException("Request deadline exceeded")
        socket.soTimeout = remaining.coerceAtMost(SOCKET_TIMEOUT_MS.toLong()).toInt()
    }

    private fun readAsciiLine(
        socket: Socket,
        input: BufferedInputStream,
        maxBytes: Int,
        deadlineElapsedMillis: Long
    ): String? {
        val out = ByteArrayOutputStream()
        var rawBytes = 0
        while (true) {
            if (clock.elapsedRealtimeMillis() >= deadlineElapsedMillis) {
                throw SocketTimeoutException("Request deadline exceeded")
            }
            if (input.available() == 0) {
                applyReadDeadline(socket, deadlineElapsedMillis)
            }
            val b = input.read()
            if (b == -1) return if (out.size() == 0) null else out.toString(Charsets.ISO_8859_1.name())
            if (b == '\n'.code) break
            // Count raw bytes including '\r' so a continuous '\r' stream cannot bypass maxBytes.
            if (++rawBytes > maxBytes) return null
            if (b != '\r'.code) {
                out.write(b)
            }
        }
        return out.toString(Charsets.ISO_8859_1.name())
    }

    private fun readHeaders(
        socket: Socket,
        input: BufferedInputStream,
        deadlineElapsedMillis: Long
    ): Map<String, String>? {
        val map = LinkedHashMap<String, String>()
        var totalBytes = 0
        var count = 0
        while (true) {
            val line = readAsciiLine(socket, input, MAX_HEADER_LINE_BYTES, deadlineElapsedMillis) ?: return null
            if (line.isEmpty()) break
            count++
            totalBytes += line.length + 2
            if (count > MAX_HEADER_COUNT || totalBytes > MAX_TOTAL_HEADER_BYTES) return null
            val sep = line.indexOf(':')
            if (sep > 0) {
                val key = line.substring(0, sep).trim().lowercase(Locale.US)
                val value = line.substring(sep + 1).trim()
                map[key] = value
            }
        }
        return map
    }

    private fun readExactBytes(
        socket: Socket,
        input: BufferedInputStream,
        length: Int,
        deadlineElapsedMillis: Long
    ): ByteArray? {
        val buffer = ByteArray(length)
        var offset = 0
        while (offset < length) {
            if (clock.elapsedRealtimeMillis() >= deadlineElapsedMillis) {
                throw SocketTimeoutException("Request deadline exceeded")
            }
            if (input.available() == 0) {
                applyReadDeadline(socket, deadlineElapsedMillis)
            }
            val read = input.read(buffer, offset, length - offset)
            if (read == -1) return null
            offset += read
        }
        return buffer
    }

    private fun writeHtml(output: OutputStream, code: Int, reason: String, html: String) {
        writeResponse(output, code, reason, "text/html; charset=utf-8", html.toByteArray(Charsets.UTF_8))
    }

    private fun writeJson(output: OutputStream, code: Int, reason: String, jsonBody: String) {
        writeResponse(output, code, reason, "application/json; charset=utf-8", jsonBody.toByteArray(Charsets.UTF_8))
    }

    private fun writeResponse(
        output: OutputStream,
        code: Int,
        reason: String,
        contentType: String,
        body: ByteArray
    ) {
        val header = buildString {
            append("HTTP/1.1 ").append(code).append(' ').append(reason).append("\r\n")
            append("Content-Type: ").append(contentType).append("\r\n")
            append("Content-Length: ").append(body.size).append("\r\n")
            append("Connection: close\r\n")
            append("Cache-Control: no-store, no-cache, must-revalidate\r\n")
            append("Pragma: no-cache\r\n")
            append("X-Content-Type-Options: nosniff\r\n")
            append("X-Frame-Options: DENY\r\n")
            append("Referrer-Policy: no-referrer\r\n")
            append("Content-Security-Policy: default-src 'none'; style-src 'unsafe-inline'; script-src 'unsafe-inline'; connect-src 'self'; form-action 'self'\r\n")
            append("\r\n")
        }
        output.write(header.toByteArray(Charsets.ISO_8859_1))
        output.write(body)
        output.flush()
    }

    private fun constantTimeEquals(a: String, b: String): Boolean =
        MessageDigest.isEqual(a.toByteArray(Charsets.UTF_8), b.toByteArray(Charsets.UTF_8))

    @Serializable
    private data class PairingPayloadDto(
        val token: String? = null,
        val code: String? = null,
        val serverUrl: String? = null,
        val authMethod: String? = null,
        val email: String? = null,
        val password: String? = null,
        val apiKey: String? = null,
        val customHeaders: List<CustomHeader> = emptyList()
    )

    companion object {
        private const val TAG = "LocalPairingSession"
        private const val MAX_WORKERS = 4
        private const val SOCKET_TIMEOUT_MS = 5_000
        private const val REQUEST_DEADLINE_MS = 8_000L
        private const val MAX_REQUEST_LINE_BYTES = 2_048
        private const val MAX_HEADER_LINE_BYTES = 2_048
        private const val MAX_TOTAL_HEADER_BYTES = 8_192
        private const val MAX_HEADER_COUNT = 64
        private const val MAX_BODY_BYTES = 16_384
        private const val MAX_FAILED_CODE_ATTEMPTS = 5

        internal fun escapeHtml(value: String): String = buildString(value.length) {
            for (ch in value) {
                when (ch) {
                    '&' -> append("&amp;")
                    '<' -> append("&lt;")
                    '>' -> append("&gt;")
                    '"' -> append("&quot;")
                    '\'' -> append("&#39;")
                    else -> append(ch)
                }
            }
        }

        internal fun buildPairingHtml(
            prefillServerUrl: String,
            defaultAuthMethod: AuthMethod,
            prefillToken: String?
        ): String {
            val escapedUrl = escapeHtml(prefillServerUrl)
            val escapedToken = escapeHtml(prefillToken.orEmpty())
            val isApiKey = defaultAuthMethod == AuthMethod.ApiKey
            val needsCode = prefillToken == null
            return """
<!DOCTYPE html>
<html lang="en">
<head>
<meta charset="utf-8">
<meta name="viewport" content="width=device-width,initial-scale=1">
<title>ImmichTV Sign-in</title>
<style>
  :root { color-scheme: dark; }
  body { font-family: system-ui, -apple-system, sans-serif; background:#111318; color:#eceef4; margin:0; padding:20px; }
  .card { max-width:460px; margin:0 auto; background:#1b1e26; border-radius:16px; padding:22px; box-shadow:0 8px 24px rgba(0,0,0,.4); }
  h1 { margin:0 0 6px; font-size:22px; }
  p.sub { margin:0 0 18px; color:#a4abb9; font-size:14px; line-height:1.4; }
  .notice { background:#272419; color:#f2d28b; border-radius:10px; padding:10px 12px; font-size:12px; margin-bottom:16px; }
  label { display:block; font-size:13px; color:#c8cdd8; margin:12px 0 6px; }
  input { width:100%; box-sizing:border-box; padding:11px 12px; border-radius:10px; border:1px solid #353b4a; background:#12151c; color:#fff; font-size:15px; }
  input:focus { outline:2px solid #8ab4f8; border-color:transparent; }
  .tabs { display:flex; gap:8px; margin:14px 0 6px; }
  .tab { flex:1; padding:10px; border-radius:10px; border:1px solid #353b4a; background:#12151c; color:#c8cdd8; font-weight:600; cursor:pointer; }
  .tab.active { background:#8ab4f8; color:#0b1320; border-color:#8ab4f8; }
  .btn { width:100%; margin-top:18px; padding:13px; border:none; border-radius:10px; background:#8ab4f8; color:#0b1320; font-size:16px; font-weight:700; cursor:pointer; }
  .btn:disabled { opacity:.6; }
  .btn-sec { width:auto; margin-top:8px; padding:8px 12px; font-size:13px; background:#2a303f; color:#eceef4; }
  .hdr-row { display:flex; gap:6px; margin-top:8px; }
  .hdr-row input { flex:1; }
  .hdr-row button { background:#3a2629; color:#ffb4ab; border:none; border-radius:8px; padding:0 12px; cursor:pointer; }
  .status { margin-top:14px; font-size:14px; padding:10px 12px; border-radius:10px; display:none; }
  .status.err { display:block; background:#3b1e22; color:#ffb4ab; }
  .status.ok { display:block; background:#1c3324; color:#a6e3b9; }
  .hidden { display:none; }
  details { margin-top:14px; border-top:1px solid #2b303d; padding-top:10px; }
  summary { cursor:pointer; color:#b7bfcf; font-size:14px; }
</style>
</head>
<body>
<div class="card">
  <h1>ImmichTV</h1>
  <p class="sub">Enter your Immich details below and send them straight to your TV.</p>
  <div class="notice">Local Wi-Fi pairing — only submit credentials on a trusted home network.</div>
  <form id="f" autocomplete="off" novalidate>
    <input type="hidden" id="token" value="$escapedToken">
    ${if (needsCode) """<label for="code">6-digit code shown on TV</label><input id="code" inputmode="numeric" maxlength="6" placeholder="123456" required>""" else ""}
    <label for="url">Server URL</label>
    <input id="url" type="url" value="$escapedUrl" placeholder="https://photos.example.com" required>
    <div class="tabs">
      <button type="button" id="t-pass" class="tab ${if (!isApiKey) "active" else ""}">Email &amp; Password</button>
      <button type="button" id="t-key" class="tab ${if (isApiKey) "active" else ""}">API Key</button>
    </div>
    <div id="pass-fields" class="${if (isApiKey) "hidden" else ""}">
      <label for="email">Email</label>
      <input id="email" type="email" placeholder="you@example.com">
      <label for="pass">Password</label>
      <input id="pass" type="password">
    </div>
    <div id="key-fields" class="${if (!isApiKey) "hidden" else ""}">
      <label for="apikey">Immich API Key</label>
      <input id="apikey" type="password" placeholder="Paste API key from Immich Account Settings">
    </div>
    <details>
      <summary>Custom HTTP headers (optional)</summary>
      <div id="hdrs"></div>
      <button type="button" class="btn btn-sec" id="add-hdr">+ Add header</button>
    </details>
    <button type="submit" class="btn" id="submit">Send to TV</button>
    <div id="status" class="status"></div>
  </form>
</div>
<script>
let mode = "${if (isApiKey) "api_key" else "password"}";
const tPass = document.getElementById('t-pass'), tKey = document.getElementById('t-key');
const passFields = document.getElementById('pass-fields'), keyFields = document.getElementById('key-fields');
function setMode(m) {
  mode = m;
  tPass.classList.toggle('active', m === 'password');
  tKey.classList.toggle('active', m === 'api_key');
  passFields.classList.toggle('hidden', m !== 'password');
  keyFields.classList.toggle('hidden', m !== 'api_key');
}
tPass.onclick = () => setMode('password');
tKey.onclick = () => setMode('api_key');
const hdrs = document.getElementById('hdrs');
document.getElementById('add-hdr').onclick = () => {
  if (hdrs.children.length >= $MAX_CUSTOM_HEADERS) return;
  const row = document.createElement('div');
  row.className = 'hdr-row';
  row.innerHTML = '<input placeholder="Header name (e.g. CF-Access-Client-Id)" class="hn"><input placeholder="Value" type="password" class="hv"><button type="button">&times;</button>';
  row.querySelector('button').onclick = () => row.remove();
  hdrs.appendChild(row);
};
document.getElementById('f').onsubmit = async (e) => {
  e.preventDefault();
  const st = document.getElementById('status');
  const btn = document.getElementById('submit');
  st.className = 'status'; st.textContent = '';
  btn.disabled = true;
  const customHeaders = [];
  for (const row of hdrs.children) {
    const n = row.querySelector('.hn').value.trim();
    const v = row.querySelector('.hv').value.trim();
    if (n || v) customHeaders.push({ name: n, value: v });
  }
  const body = {
    token: document.getElementById('token').value || null,
    code: document.getElementById('code') ? document.getElementById('code').value : null,
    serverUrl: document.getElementById('url').value,
    authMethod: mode,
    email: document.getElementById('email').value,
    password: document.getElementById('pass').value,
    apiKey: document.getElementById('apikey').value,
    customHeaders
  };
  try {
    const res = await fetch('/api/pair', {
      method: 'POST',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify(body)
    });
    const data = await res.json().catch(() => ({}));
    if (res.ok && data.ok) {
      st.className = 'status ok';
      st.textContent = 'Sent to your TV! You can close this tab and check your TV screen.';
    } else {
      st.className = 'status err';
      st.textContent = data.error || 'Could not send details to TV.';
      btn.disabled = false;
    }
  } catch (_) {
    st.className = 'status err';
    st.textContent = 'Connection lost. Make sure your phone and TV are on the same Wi-Fi.';
    btn.disabled = false;
  }
};
</script>
</body>
</html>
            """.trimIndent()
        }
    }
}
