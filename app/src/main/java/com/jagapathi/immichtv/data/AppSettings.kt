package com.jagapathi.immichtv.data

import androidx.datastore.core.CorruptionException
import androidx.datastore.core.Serializer
import com.jagapathi.immichtv.model.UserProfile
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.InputStream
import java.io.OutputStream

@Serializable
data class AppSettings(
    val profiles: List<UserProfile> = emptyList(),
    val activeProfileId: String? = null,
    val theme: AppTheme = AppTheme.System,
    val viewer: ViewerPreferences = ViewerPreferences(),
    val slideshow: SlideshowPreferences = SlideshowPreferences(),
    val screensaver: ScreensaverPreferences = ScreensaverPreferences()
) {
    val activeProfile: UserProfile? get() = profiles.find { it.id == activeProfileId }
}

enum class AppTheme {
    System, Light, Dark
}

/** Image resolution requested by the full-screen viewer and screensaver. */
enum class PhotoQuality {
    /** Fast Immich preview thumbnail (~1440px). */
    Preview,

    /** Full-resolution Immich fullsize image (ideal for 4K TVs; falls back to preview on error). */
    Fullsize
}

@Serializable
data class ViewerPreferences(
    val photoQuality: PhotoQuality = PhotoQuality.Preview,
    val autoPlayLivePhotos: Boolean = true
)

@Serializable
data class SlideshowPreferences(
    val intervalSeconds: Int = DEFAULT_INTERVAL_SECONDS,
    val shuffle: Boolean = false,
    val kenBurns: Boolean = true,
    val showCaption: Boolean = true,
    val showClock: Boolean = false
) {
    companion object {
        const val DEFAULT_INTERVAL_SECONDS = 10
        val SupportedIntervals = listOf(5, 10, 15, 30, 60)
        fun normalizeInterval(seconds: Int): Int =
            SupportedIntervals.minByOrNull { kotlin.math.abs(it - seconds) } ?: DEFAULT_INTERVAL_SECONDS
    }
}

enum class ScreensaverSource {
    Favorites,
    Recent,
    All
}

@Serializable
data class ScreensaverPreferences(
    /** Explicit opt-in: DreamService never exposes photos until enabled in Settings. */
    val enabled: Boolean = false,
    /** Profile explicitly authorized to supply photos to the TV screensaver. */
    val profileId: String? = null,
    /** Explicit opt-in required before a PIN-locked profile's photos can appear on the screensaver. */
    val allowWhenPinLocked: Boolean = false,
    val source: ScreensaverSource = ScreensaverSource.Favorites,
    val intervalSeconds: Int = SlideshowPreferences.DEFAULT_INTERVAL_SECONDS,
    val kenBurns: Boolean = true,
    val showClock: Boolean = true,
    val showCaption: Boolean = true
)

/**
 * Stores [AppSettings] as JSON encrypted with [cipher], since they contain session tokens. Anything that
 * can't be decrypted or parsed (e.g. the Keystore key was lost) is reported as corrupt, so the
 * DataStore's corruption handler resets it instead of the app crashing.
 */
class AppSettingsSerializer(private val cipher: AesGcmCipher) : Serializer<AppSettings> {
    private val json = Json {
        ignoreUnknownKeys = true
        coerceInputValues = true
    }

    override val defaultValue = AppSettings()

    override suspend fun readFrom(input: InputStream): AppSettings {
        val encrypted = input.readBytes()
        return try {
            json.decodeFromString(cipher.decrypt(encrypted).decodeToString())
        } catch (e: Exception) {
            throw CorruptionException("Stored settings are unreadable", e)
        }
    }

    override suspend fun writeTo(t: AppSettings, output: OutputStream) {
        output.write(cipher.encrypt(json.encodeToString(t).encodeToByteArray()))
    }
}
