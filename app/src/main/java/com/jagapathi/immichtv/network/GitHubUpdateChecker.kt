package com.jagapathi.immichtv.network

import com.jagapathi.immichtv.R
import com.jagapathi.immichtv.ui.components.UiText
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import java.util.concurrent.TimeUnit

/** Parsed semantic version supporting tags like `2.1`, `v2.2.0`, and `v2.3.0-beta.10`. */
data class AppVersion(
    val parts: List<Int>,
    val preRelease: String? = null
) : Comparable<AppVersion> {

    override fun compareTo(other: AppVersion): Int {
        val maxLen = maxOf(parts.size, other.parts.size)
        for (i in 0 until maxLen) {
            val a = parts.getOrElse(i) { 0 }
            val b = other.parts.getOrElse(i) { 0 }
            if (a != b) return a.compareTo(b)
        }
        return when {
            preRelease == null && other.preRelease == null -> 0
            preRelease == null -> 1 // Stable > pre-release for the same numeric version
            other.preRelease == null -> -1
            else -> comparePreRelease(preRelease, other.preRelease)
        }
    }

    companion object {
        fun parse(raw: String): AppVersion? {
            val cleaned = raw.trim().removePrefix("v").removePrefix("V")
            if (cleaned.isEmpty()) return null
            val dashIndex = cleaned.indexOf('-')
            val numericPart = if (dashIndex >= 0) cleaned.substring(0, dashIndex) else cleaned
            val preRelease = if (dashIndex >= 0) cleaned.substring(dashIndex + 1).takeIf { it.isNotBlank() } else null
            val rawParts = numericPart.split('.')
            if (rawParts.isEmpty()) return null
            val parsedParts = rawParts.map { segment ->
                if (segment.isEmpty() || !segment.all { it.isDigit() }) return null
                segment.toIntOrNull() ?: return null
            }
            return AppVersion(parts = parsedParts, preRelease = preRelease)
        }

        /** SemVer 2.0.0 dot-separated pre-release comparison (numeric identifiers compared numerically). */
        private fun comparePreRelease(a: String, b: String): Int {
            val aIds = a.split('.')
            val bIds = b.split('.')
            val minLen = minOf(aIds.size, bIds.size)
            for (i in 0 until minLen) {
                val ai = aIds[i]
                val bi = bIds[i]
                if (ai == bi) continue
                val aNum = ai.toLongOrNull()
                val bNum = bi.toLongOrNull()
                return when {
                    aNum != null && bNum != null -> aNum.compareTo(bNum)
                    aNum != null -> -1 // Numeric identifiers have lower precedence than alphanumeric.
                    bNum != null -> 1
                    else -> ai.compareTo(bi, ignoreCase = true)
                }
            }
            return aIds.size.compareTo(bIds.size)
        }
    }
}

sealed interface UpdateCheckResult {
    data class UpToDate(val currentVersion: String) : UpdateCheckResult
    data class UpdateAvailable(
        val latestTag: String,
        val releaseUrl: String,
        val releaseNotes: String?
    ) : UpdateCheckResult
    data class Error(val message: UiText) : UpdateCheckResult
}

/** Manual, user-initiated app update checker. Never called automatically at launch. */
interface UpdateChecker {
    suspend fun checkForUpdate(currentVersion: String): UpdateCheckResult
}

/**
 * Checks GitHub's public Releases API for a newer ImmichTV release when explicitly requested from
 * Settings. Uses a clean unauthenticated [OkHttpClient] (never attaching Immich credentials or
 * custom proxy headers).
 */
class GitHubUpdateChecker(
    baseOkHttpClient: OkHttpClient,
    private val releaseApiUrl: String = DEFAULT_RELEASE_API_URL
) : UpdateChecker {

    private val client: OkHttpClient = baseOkHttpClient.newBuilder()
        .connectTimeout(TIMEOUT_SECONDS, TimeUnit.SECONDS)
        .readTimeout(TIMEOUT_SECONDS, TimeUnit.SECONDS)
        .callTimeout(CALL_TIMEOUT_SECONDS, TimeUnit.SECONDS)
        .followSslRedirects(false)
        .build()

    private val json = Json {
        ignoreUnknownKeys = true
        coerceInputValues = true
    }

    override suspend fun checkForUpdate(currentVersion: String): UpdateCheckResult =
        withContext(Dispatchers.IO) {
            try {
                val request = Request.Builder()
                    .url(releaseApiUrl)
                    .header("Accept", "application/vnd.github+json")
                    .header("User-Agent", "ImmichTV/$currentVersion")
                    .get()
                    .build()

                client.newCall(request).execute().use { response ->
                    if (!response.isSuccessful) {
                        val message = when (response.code) {
                            404 -> UiText(R.string.error_server_not_found)
                            in 500..599 -> UiText(R.string.error_server, response.code)
                            else -> UiText(R.string.error_client_rejected, response.code)
                        }
                        return@withContext UpdateCheckResult.Error(message)
                    }
                    // Cap response size so a captive portal or misbehaving proxy can't OOM the TV.
                    val body = response.peekBody(MAX_RESPONSE_BYTES).string()
                    val dto = json.decodeFromString<GitHubReleaseDto>(body)
                    val latestTag = dto.tagName.trim()
                    val latestVersion = AppVersion.parse(latestTag)
                    val current = AppVersion.parse(currentVersion)
                    if (latestVersion == null || current == null) {
                        return@withContext UpdateCheckResult.Error(UiText(R.string.error_unexpected_response))
                    }
                    if (latestVersion > current) {
                        val safeUrl = sanitizeReleaseUrl(dto.htmlUrl) ?: FALLBACK_RELEASES_URL
                        val notes = dto.body
                            ?.lineSequence()
                            ?.map { it.trim() }
                            ?.filter { it.isNotEmpty() }
                            ?.take(4)
                            ?.joinToString("\n")
                            ?.take(MAX_RELEASE_NOTES_LENGTH)
                            ?.takeIf { it.isNotBlank() }
                        UpdateCheckResult.UpdateAvailable(
                            latestTag = latestTag,
                            releaseUrl = safeUrl,
                            releaseNotes = notes
                        )
                    } else {
                        UpdateCheckResult.UpToDate(currentVersion)
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                UpdateCheckResult.Error(e.toUserMessage())
            }
        }

    @Serializable
    private data class GitHubReleaseDto(
        @SerialName("tag_name") val tagName: String = "",
        @SerialName("html_url") val htmlUrl: String? = null,
        val body: String? = null
    )

    companion object {
        const val DEFAULT_RELEASE_API_URL = "https://api.github.com/repos/gondhijagapathi/ImmichTV/releases/latest"
        const val FALLBACK_RELEASES_URL = "https://github.com/gondhijagapathi/ImmichTV/releases/latest"
        private const val ALLOWED_HOST = "github.com"
        private val ALLOWED_PATH_PREFIX = listOf("gondhijagapathi", "ImmichTV", "releases")
        private const val TIMEOUT_SECONDS = 10L
        private const val CALL_TIMEOUT_SECONDS = 15L
        private const val MAX_RESPONSE_BYTES = 256L * 1024L
        private const val MAX_RELEASE_NOTES_LENGTH = 280

        /** Parses and normalizes a release URL so path traversal (`..`) or scheme downgrade can't slip through. */
        internal fun sanitizeReleaseUrl(rawUrl: String?): String? {
            val trimmed = rawUrl?.trim()?.takeIf { it.isNotEmpty() } ?: return null
            val parsed = trimmed.toHttpUrlOrNull() ?: return null
            if (parsed.scheme != "https" ||
                !parsed.host.equals(ALLOWED_HOST, ignoreCase = true) ||
                parsed.port != 443 ||
                parsed.username.isNotEmpty() ||
                parsed.password.isNotEmpty() ||
                parsed.encodedFragment != null
            ) {
                return null
            }
            val segments = parsed.pathSegments
            if (segments.size < ALLOWED_PATH_PREFIX.size) return null
            for (i in ALLOWED_PATH_PREFIX.indices) {
                if (!segments[i].equals(ALLOWED_PATH_PREFIX[i], ignoreCase = true)) return null
            }
            return parsed.toString()
        }
    }
}
