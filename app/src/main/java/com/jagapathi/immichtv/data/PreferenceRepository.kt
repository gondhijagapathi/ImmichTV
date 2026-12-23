package com.jagapathi.immichtv.data

import android.util.Log
import androidx.datastore.core.DataStore
import com.jagapathi.immichtv.model.CustomHeader
import com.jagapathi.immichtv.model.ImmichCredentials
import com.jagapathi.immichtv.model.ProfilePin
import com.jagapathi.immichtv.model.UserProfile
import com.jagapathi.immichtv.network.ImmichApiConfig
import com.jagapathi.immichtv.network.sanitizeCustomHeaders
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.IOException

class PreferenceRepository(
    private val dataStore: DataStore<AppSettings>,
    scope: CoroutineScope
) : ImmichApiConfig {

    private val stateLock = Any()
    private val writeMutex = Mutex()

    private val _settings = MutableStateFlow<AppSettings?>(null)

    /** The stored settings, or null until they have been read from disk. */
    val settings: StateFlow<AppSettings?> = _settings.asStateFlow()

    private val _isLoaded = MutableStateFlow(false)

    /** True once the initial settings have been read from disk (or written). */
    val isLoaded: StateFlow<Boolean> = _isLoaded.asStateFlow()

    private val _profiles = MutableStateFlow<List<UserProfile>>(emptyList())
    val profiles: StateFlow<List<UserProfile>> = _profiles.asStateFlow()

    private val _activeProfile = MutableStateFlow<UserProfile?>(null)
    val activeProfile: StateFlow<UserProfile?> = _activeProfile.asStateFlow()

    private val _theme = MutableStateFlow(AppTheme.System)
    val theme: StateFlow<AppTheme> = _theme.asStateFlow()

    private val _viewerPreferences = MutableStateFlow(ViewerPreferences())
    val viewerPreferences: StateFlow<ViewerPreferences> = _viewerPreferences.asStateFlow()

    private val _slideshowPreferences = MutableStateFlow(SlideshowPreferences())
    val slideshowPreferences: StateFlow<SlideshowPreferences> = _slideshowPreferences.asStateFlow()

    private val _screensaverPreferences = MutableStateFlow(ScreensaverPreferences())
    val screensaverPreferences: StateFlow<ScreensaverPreferences> = _screensaverPreferences.asStateFlow()

    init {
        scope.launch {
            val initial = try {
                dataStore.data.first()
            } catch (e: IOException) {
                Log.e(TAG, "Couldn't read settings", e)
                AppSettings()
            }
            publish(initial, onlyIfUninitialized = true)
        }
    }

    override val credentials: ImmichCredentials?
        get() = _activeProfile.value?.credentials

    override val baseUrl: String?
        get() = credentials?.serverUrl

    override val accessToken: String?
        get() = credentials?.accessToken

    suspend fun getAllProfiles(): List<UserProfile> = dataStore.data.first().profiles

    fun findProfile(profileId: String): UserProfile? = _profiles.value.find { it.id == profileId }

    /**
     * Adds or updates [profile] (matching either its [UserProfile.id] or the same server + Immich
     * user ID so upgraded legacy profiles are updated in place). It becomes active when [setActive]
     * is true, when it replaces the active profile, or when no other profile is active.
     *
     * Returns the previous profile entry if one was replaced, or null when a new entry was added.
     */
    suspend fun saveProfile(
        profile: UserProfile,
        setActive: Boolean = false,
        preserveExistingPin: Boolean = true
    ): UserProfile? {
        var replaced: UserProfile? = null
        updateSettings { settings ->
            val existing = settings.profiles.find {
                it.id == profile.id || it.matchesAccount(profile.credentials.serverUrl, profile.immichUserId)
            }
            replaced = existing
            val merged = if (existing != null && preserveExistingPin && profile.pinHash == null) {
                profile.copy(pinHash = existing.pinHash)
            } else {
                profile
            }
            val updatedProfiles = if (existing != null) {
                settings.profiles.map { if (it.id == existing.id) merged else it }
            } else {
                settings.profiles + merged
            }
            val nextActiveId = when {
                setActive -> merged.id
                existing != null && settings.activeProfileId == existing.id -> merged.id
                else -> settings.activeProfile?.id ?: merged.id
            }
            val nextScreensaver = if (existing != null && settings.screensaver.profileId == existing.id) {
                settings.screensaver.copy(profileId = merged.id)
            } else {
                settings.screensaver
            }
            settings.copy(
                profiles = updatedProfiles,
                activeProfileId = nextActiveId,
                screensaver = nextScreensaver
            )
        }
        return replaced
    }

    /**
     * Updates a profile's metadata only if it still exists with [expectedAccessToken], so a
     * background refresh can never resurrect a signed-out profile or overwrite a newer login.
     */
    suspend fun updateProfileIfSameToken(
        profileId: String,
        expectedAccessToken: String,
        transform: (UserProfile) -> UserProfile
    ): UserProfile? {
        var updatedProfile: UserProfile? = null
        updateSettings { settings ->
            val current = settings.profiles.find { it.id == profileId }
            if (current == null || current.credentials.accessToken != expectedAccessToken) {
                return@updateSettings settings
            }
            val next = transform(current)
            updatedProfile = next
            if (next == current) return@updateSettings settings
            settings.copy(profiles = settings.profiles.map { if (it.id == profileId) next else it })
        }
        return updatedProfile
    }

    suspend fun setActiveProfile(profileId: String): Boolean {
        var activated = false
        updateSettings { settings ->
            if (settings.profiles.any { it.id == profileId }) {
                activated = true
                settings.copy(activeProfileId = profileId)
            } else {
                settings
            }
        }
        return activated
    }

    suspend fun setProfilePin(profileId: String, pin: ProfilePin?): Boolean {
        var updated = false
        updateSettings { settings ->
            if (settings.profiles.none { it.id == profileId }) return@updateSettings settings
            updated = true
            // Adding or changing a PIN revokes any previous PIN-bypass opt-in on the screensaver
            // so newly locked photos never appear without explicit re-confirmation.
            val nextScreensaver = if (pin != null && settings.screensaver.profileId == profileId) {
                settings.screensaver.copy(allowWhenPinLocked = false)
            } else {
                settings.screensaver
            }
            settings.copy(
                profiles = settings.profiles.map {
                    if (it.id == profileId) it.copy(pinHash = pin) else it
                },
                screensaver = nextScreensaver
            )
        }
        return updated
    }

    suspend fun updateProfileCustomHeaders(
        profileId: String,
        customHeaders: List<CustomHeader>
    ): Boolean = updateProfileCustomHeaders(profileId) { customHeaders }

    suspend fun updateProfileCustomHeaders(
        profileId: String,
        transform: (List<CustomHeader>) -> List<CustomHeader>
    ): Boolean {
        var updated = false
        updateSettings { settings ->
            val target = settings.profiles.find { it.id == profileId } ?: return@updateSettings settings
            val sanitized = sanitizeCustomHeaders(transform(target.credentials.customHeaders))
            updated = true
            settings.copy(
                profiles = settings.profiles.map {
                    if (it.id == profileId) {
                        it.copy(credentials = it.credentials.copy(customHeaders = sanitized))
                    } else {
                        it
                    }
                }
            )
        }
        return updated
    }

    /** Removes [profileId] and returns whether it was the active profile at the time of deletion. */
    suspend fun deleteProfile(profileId: String): Boolean {
        var wasActive = false
        updateSettings { settings ->
            wasActive = settings.activeProfileId == profileId
            val nextScreensaver = if (settings.screensaver.profileId == profileId) {
                settings.screensaver.copy(enabled = false, profileId = null, allowWhenPinLocked = false)
            } else {
                settings.screensaver
            }
            settings.copy(
                profiles = settings.profiles.filterNot { it.id == profileId },
                activeProfileId = settings.activeProfileId.takeIf { it != profileId },
                screensaver = nextScreensaver
            )
        }
        return wasActive
    }

    suspend fun clearCredentials() {
        updateSettings { settings ->
            val activeId = settings.activeProfileId ?: return@updateSettings settings
            val nextScreensaver = if (settings.screensaver.profileId == activeId) {
                settings.screensaver.copy(enabled = false, profileId = null, allowWhenPinLocked = false)
            } else {
                settings.screensaver
            }
            settings.copy(
                profiles = settings.profiles.filterNot { it.id == activeId },
                activeProfileId = null,
                screensaver = nextScreensaver
            )
        }
    }

    suspend fun setTheme(theme: AppTheme) {
        updateSettings { it.copy(theme = theme) }
    }

    suspend fun updateViewerPreferences(transform: (ViewerPreferences) -> ViewerPreferences) {
        updateSettings { it.copy(viewer = transform(it.viewer)) }
    }

    suspend fun updateSlideshowPreferences(transform: (SlideshowPreferences) -> SlideshowPreferences) {
        updateSettings { settings ->
            val next = transform(settings.slideshow)
            settings.copy(
                slideshow = next.copy(
                    intervalSeconds = SlideshowPreferences.normalizeInterval(next.intervalSeconds)
                )
            )
        }
    }

    suspend fun updateScreensaverPreferences(transform: (ScreensaverPreferences) -> ScreensaverPreferences) {
        updateSettings { settings ->
            val next = transform(settings.screensaver)
            val validProfile = next.profileId?.takeIf { id -> settings.profiles.any { it.id == id } }
            val profileChanged = validProfile != settings.screensaver.profileId
            settings.copy(
                screensaver = next.copy(
                    enabled = next.enabled && validProfile != null,
                    profileId = validProfile,
                    allowWhenPinLocked = next.allowWhenPinLocked && validProfile != null && !profileChanged,
                    intervalSeconds = SlideshowPreferences.normalizeInterval(next.intervalSeconds)
                )
            )
        }
    }

    private suspend fun updateSettings(transform: (AppSettings) -> AppSettings): AppSettings =
        writeMutex.withLock {
            val updated = dataStore.updateData(transform)
            // Publish synchronously before returning so callers immediately see the new state/credentials.
            publish(updated)
            updated
        }

    private fun publish(newSettings: AppSettings, onlyIfUninitialized: Boolean = false) {
        synchronized(stateLock) {
            if (onlyIfUninitialized && _settings.value != null) return
            // Publish derived flows before _settings and _isLoaded so lock-free readers gated on
            // readiness (such as MainActivity startup) never observe stale defaults.
            _profiles.value = newSettings.profiles
            _activeProfile.value = newSettings.activeProfile
            _theme.value = newSettings.theme
            _viewerPreferences.value = newSettings.viewer
            _slideshowPreferences.value = newSettings.slideshow
            _screensaverPreferences.value = newSettings.screensaver
            _settings.value = newSettings
            _isLoaded.value = true
        }
    }

    private companion object {
        const val TAG = "PreferenceRepository"
    }
}
