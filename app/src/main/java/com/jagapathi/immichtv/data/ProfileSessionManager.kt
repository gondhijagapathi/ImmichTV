package com.jagapathi.immichtv.data

import android.util.Log
import com.jagapathi.immichtv.model.AuthMethod
import com.jagapathi.immichtv.model.CustomHeader
import com.jagapathi.immichtv.model.ImmichCredentials
import com.jagapathi.immichtv.model.ImmichUserDto
import com.jagapathi.immichtv.model.ProfilePin
import com.jagapathi.immichtv.model.UserProfile
import com.jagapathi.immichtv.network.ImmichApiService
import com.jagapathi.immichtv.network.sanitizeCustomHeaders
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import kotlin.math.ceil

sealed interface PinVerificationResult {
    data object Verified : PinVerificationResult
    data class Incorrect(val attemptsRemaining: Int) : PinVerificationResult
    data class LockedOut(val remainingSeconds: Int) : PinVerificationResult
}

/** Thrown when a "Forgot PIN?" sign-in authenticates as a different Immich account. */
class WrongResetAccountException(val expectedName: String) : Exception("Signed in as a different account")

/**
 * Coordinates signing in, switching, refreshing, removing, and PIN-checking profiles so every
 * screen shares the same cache-clearing, session-revocation, and avatar-caching behavior.
 */
class ProfileSessionManager(
    private val repository: PreferenceRepository,
    private val apiService: ImmichApiService,
    private val avatarStore: ProfileAvatarStore,
    private val clearMediaCaches: suspend () -> Unit,
    private val clockMillis: () -> Long = { System.nanoTime() / 1_000_000L },
    private val pinIterations: Int = ProfilePin.DEFAULT_ITERATIONS
) {
    private data class PinThrottle(val failures: Int = 0, val lockedUntilMillis: Long = 0L)

    private val throttleLock = Any()
    private val throttles = mutableMapOf<String, PinThrottle>()

    val profiles: StateFlow<List<UserProfile>> = repository.profiles
    val activeProfile: StateFlow<UserProfile?> = repository.activeProfile
    val avatarVersions: StateFlow<Map<String, Long>> = avatarStore.versions

    fun avatarFile(profileId: String): File? = avatarStore.existingFileFor(profileId)

    /**
     * Signs in with email and password and activates the profile. If [resetPinProfileId] is
     * supplied, the authenticated account must match that profile; its PIN is then cleared instead
     * of preserved.
     */
    suspend fun signIn(
        serverUrl: String,
        email: String,
        password: String,
        customHeaders: List<CustomHeader> = emptyList(),
        resetPinProfileId: String? = null
    ): UserProfile {
        val sanitizedHeaders = sanitizeCustomHeaders(customHeaders)
        val expectedResetProfile = resetPinProfileId?.let { repository.findProfile(it) }
        val session = apiService.login(serverUrl, email, password, sanitizedHeaders)
        val credentials = ImmichCredentials(
            serverUrl = serverUrl,
            accessToken = session.accessToken,
            authMethod = AuthMethod.SessionToken,
            customHeaders = sanitizedHeaders
        )
        val user = try {
            apiService.getUserMe(credentials = credentials)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            revokeBestEffort(credentials)
            throw e
        }

        return completeSignIn(
            credentials = credentials,
            user = user,
            fallbackEmail = email,
            resetPinProfileId = resetPinProfileId,
            expectedResetProfile = expectedResetProfile
        )
    }

    /**
     * Signs in with an Immich API key (sent via `x-api-key`) and activates the profile. Useful for
     * OIDC/SSO servers with password login disabled or scoped read-only API keys.
     */
    suspend fun signInWithApiKey(
        serverUrl: String,
        apiKey: String,
        customHeaders: List<CustomHeader> = emptyList(),
        resetPinProfileId: String? = null
    ): UserProfile {
        val sanitizedHeaders = sanitizeCustomHeaders(customHeaders)
        val expectedResetProfile = resetPinProfileId?.let { repository.findProfile(it) }
        val credentials = ImmichCredentials(
            serverUrl = serverUrl,
            accessToken = apiKey,
            authMethod = AuthMethod.ApiKey,
            customHeaders = sanitizedHeaders
        )
        val user = apiService.getUserMe(credentials = credentials)

        return completeSignIn(
            credentials = credentials,
            user = user,
            fallbackEmail = null,
            resetPinProfileId = resetPinProfileId,
            expectedResetProfile = expectedResetProfile
        )
    }

    private suspend fun completeSignIn(
        credentials: ImmichCredentials,
        user: ImmichUserDto,
        fallbackEmail: String?,
        resetPinProfileId: String?,
        expectedResetProfile: UserProfile?
    ): UserProfile {
        val serverUrl = credentials.serverUrl
        if (resetPinProfileId != null) {
            val matchesExpected = expectedResetProfile != null && (
                expectedResetProfile.matchesAccount(serverUrl, user.id) ||
                    expectedResetProfile.id == UserProfile.idFor(serverUrl, user.id)
                )
            if (!matchesExpected) {
                revokeBestEffort(credentials)
                throw WrongResetAccountException(expectedResetProfile?.name ?: fallbackEmail.orEmpty())
            }
        }

        val profile = UserProfile(
            id = UserProfile.idFor(serverUrl, user.id),
            name = user.name?.ifBlank { null } ?: user.email?.ifBlank { null } ?: DEFAULT_USER_NAME,
            profilePictureUrl = user.profileImagePath?.takeIf { it.isNotBlank() }
                ?.let { apiService.getProfileImageUrl(user.id, serverUrl, user.profileChangedAt) },
            credentials = credentials,
            email = user.email?.ifBlank { null } ?: fallbackEmail,
            userId = user.id
        )

        val previousActiveId = repository.activeProfile.value?.id
        val replaced = repository.saveProfile(
            profile = profile,
            setActive = false,
            preserveExistingPin = resetPinProfileId == null
        )
        clearThrottle(profile.id)
        if (replaced != null && replaced.id != profile.id) {
            clearThrottle(replaced.id)
            avatarStore.delete(replaced.id)
        }

        val switchedAwayFromOther = previousActiveId != null &&
            previousActiveId != profile.id &&
            previousActiveId != replaced?.id
        if (switchedAwayFromOther) {
            clearCachesSafely()
        }

        if (replaced != null &&
            replaced.credentials.authMethod == AuthMethod.SessionToken &&
            (credentials.authMethod != AuthMethod.SessionToken || replaced.credentials.accessToken != credentials.accessToken)
        ) {
            revokeBestEffort(replaced.credentials)
        }

        val saved = repository.findProfile(profile.id) ?: profile
        syncAvatar(saved, forceDownload = replaced?.profilePictureUrl != saved.profilePictureUrl)
        // Activate only after cache clearing and avatar/revocation I/O finish so back-stack
        // ViewModels don't issue wasted requests for the new profile before replaceRoot pops them.
        if (repository.activeProfile.value?.id != saved.id) {
            repository.setActiveProfile(saved.id)
        }
        return saved
    }

    /** Updates the custom HTTP headers attached to requests for [profileId]. */
    suspend fun updateCustomHeaders(profileId: String, customHeaders: List<CustomHeader>): Boolean =
        repository.updateProfileCustomHeaders(profileId, customHeaders)

    /** Atomically transforms the custom HTTP headers attached to requests for [profileId]. */
    suspend fun updateCustomHeaders(
        profileId: String,
        transform: (List<CustomHeader>) -> List<CustomHeader>
    ): Boolean = repository.updateProfileCustomHeaders(profileId, transform)

    /** Activates [profileId], clearing cached media if switching from a different profile. */
    suspend fun switchToProfile(profileId: String): Boolean {
        if (repository.findProfile(profileId) == null) return false
        val previousId = repository.activeProfile.value?.id
        if (previousId == profileId) return true
        if (previousId != null) {
            clearCachesSafely()
        }
        return repository.setActiveProfile(profileId)
    }

    /**
     * Removes [profileId] locally, deletes its cached avatar, clears media caches if it was the
     * active profile, and best-effort revokes its session on the server (for session-token logins).
     * Returns true if other profiles remain.
     */
    suspend fun signOutProfile(profileId: String): Boolean {
        val profile = repository.findProfile(profileId)
            ?: return repository.profiles.value.isNotEmpty()

        val wasActive = repository.deleteProfile(profileId)
        avatarStore.delete(profileId)
        clearThrottle(profileId)
        if (wasActive) {
            clearCachesSafely()
        }
        revokeBestEffort(profile.credentials)
        return repository.profiles.value.isNotEmpty()
    }

    suspend fun setPin(profileId: String, pin: String) {
        val hash = withContext(Dispatchers.Default) { ProfilePin.create(pin, pinIterations) }
        repository.setProfilePin(profileId, hash)
        clearThrottle(profileId)
    }

    suspend fun clearPin(profileId: String) {
        repository.setProfilePin(profileId, null)
        clearThrottle(profileId)
    }

    fun lockoutRemainingSeconds(profileId: String): Int = synchronized(throttleLock) {
        val remaining = (throttles[profileId]?.lockedUntilMillis ?: 0L) - clockMillis()
        if (remaining <= 0L) 0 else ceil(remaining / 1_000.0).toInt()
    }

    suspend fun verifyPin(profileId: String, candidate: String): PinVerificationResult {
        val lockedSeconds = lockoutRemainingSeconds(profileId)
        if (lockedSeconds > 0) return PinVerificationResult.LockedOut(lockedSeconds)

        val profile = repository.findProfile(profileId) ?: return PinVerificationResult.Incorrect(0)
        val storedPin = profile.pinHash ?: return PinVerificationResult.Verified

        val matches = withContext(Dispatchers.Default) { storedPin.verify(candidate) }
        if (matches) {
            clearThrottle(profileId)
            return PinVerificationResult.Verified
        }

        return synchronized(throttleLock) {
            val now = clockMillis()
            val current = throttles[profileId]?.takeIf { it.lockedUntilMillis <= now } ?: PinThrottle()
            val nextFailures = current.failures + 1
            if (nextFailures >= MAX_FAILED_PIN_ATTEMPTS) {
                throttles[profileId] = PinThrottle(failures = 0, lockedUntilMillis = now + PIN_LOCKOUT_MILLIS)
                PinVerificationResult.LockedOut(ceil(PIN_LOCKOUT_MILLIS / 1_000.0).toInt())
            } else {
                throttles[profileId] = PinThrottle(failures = nextFailures)
                PinVerificationResult.Incorrect(MAX_FAILED_PIN_ATTEMPTS - nextFailures)
            }
        }
    }

    /** Refreshes a profile's display metadata and cached avatar in the background; ignores failures. */
    suspend fun refreshProfile(profileId: String) {
        val profile = repository.findProfile(profileId) ?: return
        val user = try {
            withTimeoutOrNull(REFRESH_TIMEOUT_MILLIS) {
                apiService.getUserMe(credentials = profile.credentials)
            } ?: return
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.d(TAG, "Skipping profile refresh for $profileId", e)
            return
        }

        val nextPictureUrl = user.profileImagePath?.takeIf { it.isNotBlank() }
            ?.let { apiService.getProfileImageUrl(user.id, profile.credentials.serverUrl, user.profileChangedAt) }
        val nextName = user.name?.ifBlank { null } ?: user.email?.ifBlank { null } ?: profile.name
        val nextEmail = user.email?.ifBlank { null } ?: profile.email

        val updated = repository.updateProfileIfSameToken(profileId, profile.credentials.accessToken) { current ->
            current.copy(name = nextName, email = nextEmail, profilePictureUrl = nextPictureUrl)
        } ?: return

        syncAvatar(updated, forceDownload = profile.profilePictureUrl != nextPictureUrl)
        pruneOrphanedAvatars()
    }

    suspend fun pruneOrphanedAvatars() {
        if (!repository.isLoaded.value) return
        avatarStore.pruneExcept(repository.profiles.value.mapTo(HashSet()) { it.id })
    }

    private suspend fun syncAvatar(profile: UserProfile, forceDownload: Boolean) {
        val url = profile.profilePictureUrl
        if (url == null) {
            avatarStore.delete(profile.id)
            return
        }
        if (!forceDownload && avatarStore.hasFile(profile.id)) return
        try {
            val bytes = withTimeoutOrNull(AVATAR_TIMEOUT_MILLIS) {
                apiService.downloadProfileImage(url, profile.credentials)
            }
            if (bytes != null && bytes.isNotEmpty()) {
                val current = repository.findProfile(profile.id)
                if (current != null &&
                    current.credentials.accessToken == profile.credentials.accessToken &&
                    current.profilePictureUrl == url
                ) {
                    avatarStore.save(profile.id, bytes)
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "Couldn't cache avatar for profile ${profile.id}", e)
        }
    }

    private suspend fun revokeBestEffort(credentials: ImmichCredentials) {
        // API keys are managed in Immich Account Settings and cannot be revoked via /auth/logout.
        if (credentials.authMethod != AuthMethod.SessionToken) return
        try {
            withTimeoutOrNull(LOGOUT_TIMEOUT_MILLIS) {
                apiService.logout(credentials = credentials)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "Couldn't revoke session on server", e)
        }
    }

    private suspend fun clearCachesSafely() {
        try {
            clearMediaCaches()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "Couldn't clear image cache", e)
        }
    }

    private fun clearThrottle(profileId: String) {
        synchronized(throttleLock) { throttles.remove(profileId) }
    }

    companion object {
        const val MAX_FAILED_PIN_ATTEMPTS = 5
        const val PIN_LOCKOUT_MILLIS = 30_000L
        private const val DEFAULT_USER_NAME = "Immich User"
        private const val LOGOUT_TIMEOUT_MILLIS = 5_000L
        private const val REFRESH_TIMEOUT_MILLIS = 10_000L
        private const val AVATAR_TIMEOUT_MILLIS = 5_000L
        private const val TAG = "ProfileSessionManager"
    }
}
