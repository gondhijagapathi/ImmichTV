package com.jagapathi.immichtv.ui.settings

import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.jagapathi.immichtv.BuildConfig
import com.jagapathi.immichtv.R
import com.jagapathi.immichtv.data.AppTheme
import com.jagapathi.immichtv.data.MediaCacheManager
import com.jagapathi.immichtv.data.PhotoQuality
import com.jagapathi.immichtv.data.PinVerificationResult
import com.jagapathi.immichtv.data.PreferenceRepository
import com.jagapathi.immichtv.data.ProfileSessionManager
import com.jagapathi.immichtv.data.ScreensaverPreferences
import com.jagapathi.immichtv.data.ScreensaverSource
import com.jagapathi.immichtv.data.SlideshowPreferences
import com.jagapathi.immichtv.data.ViewerPreferences
import com.jagapathi.immichtv.model.CustomHeader
import com.jagapathi.immichtv.model.ImmichCredentials
import com.jagapathi.immichtv.model.UserProfile
import com.jagapathi.immichtv.network.ConnectionDiagnosticsResult
import com.jagapathi.immichtv.network.CustomHeaderError
import com.jagapathi.immichtv.network.ServerDiagnosticsRunner
import com.jagapathi.immichtv.network.UpdateCheckResult
import com.jagapathi.immichtv.network.UpdateChecker
import com.jagapathi.immichtv.network.validateCustomHeader
import com.jagapathi.immichtv.screensaver.ScreensaverFeedLoader
import com.jagapathi.immichtv.screensaver.ScreensaverFeedResult
import com.jagapathi.immichtv.screensaver.ScreensaverUiState
import com.jagapathi.immichtv.ui.components.PinPromptError
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.io.File
import javax.inject.Inject

enum class SettingsPinAction {
    Change,
    Remove
}

sealed interface SettingsPinDialog {
    data class VerifyCurrent(
        val profile: UserProfile,
        val action: SettingsPinAction,
        val error: PinPromptError? = null
    ) : SettingsPinDialog

    data class SetNew(
        val profile: UserProfile,
        val isChange: Boolean
    ) : SettingsPinDialog
}

sealed interface DiagnosticsUiState {
    data object Idle : DiagnosticsUiState
    data object Testing : DiagnosticsUiState
    data class Completed(val result: ConnectionDiagnosticsResult) : DiagnosticsUiState
}

sealed interface UpdateUiState {
    data object Idle : UpdateUiState
    data object Checking : UpdateUiState
    data class Completed(val result: UpdateCheckResult) : UpdateUiState
}

@HiltViewModel
class SettingsViewModel @Inject constructor(
    private val repository: PreferenceRepository,
    private val sessionManager: ProfileSessionManager,
    private val screensaverFeedLoader: ScreensaverFeedLoader,
    private val mediaCacheManager: MediaCacheManager,
    private val diagnosticsRunner: ServerDiagnosticsRunner,
    private val updateChecker: UpdateChecker
) : ViewModel() {

    val currentTheme: StateFlow<AppTheme> = repository.theme
    val viewerPreferences: StateFlow<ViewerPreferences> = repository.viewerPreferences
    val slideshowPreferences: StateFlow<SlideshowPreferences> = repository.slideshowPreferences
    val screensaverPreferences: StateFlow<ScreensaverPreferences> = repository.screensaverPreferences
    val profiles: StateFlow<List<UserProfile>> = sessionManager.profiles
    val activeProfile: StateFlow<UserProfile?> = sessionManager.activeProfile
    val avatarVersions: StateFlow<Map<String, Long>> = sessionManager.avatarVersions

    val appVersionName: String = BuildConfig.VERSION_NAME
    val appVersionCode: Int = BuildConfig.VERSION_CODE
    val isUpdateCheckEnabled: Boolean = BuildConfig.ENABLE_UPDATE_CHECK

    private val _pinDialog = MutableStateFlow<SettingsPinDialog?>(null)
    val pinDialog: StateFlow<SettingsPinDialog?> = _pinDialog.asStateFlow()

    private val _isBusy = MutableStateFlow(false)
    val isBusy: StateFlow<Boolean> = _isBusy.asStateFlow()

    private val _pinStatusRes = MutableStateFlow<Int?>(null)
    val pinStatusRes: StateFlow<Int?> = _pinStatusRes.asStateFlow()

    private val _screensaverPreview = MutableStateFlow<ScreensaverUiState?>(null)
    internal val screensaverPreview: StateFlow<ScreensaverUiState?> = _screensaverPreview.asStateFlow()

    private val _diagnosticsState = MutableStateFlow<DiagnosticsUiState>(DiagnosticsUiState.Idle)
    val diagnosticsState: StateFlow<DiagnosticsUiState> = _diagnosticsState.asStateFlow()

    private val _cacheSizeBytes = MutableStateFlow<Long?>(null)
    val cacheSizeBytes: StateFlow<Long?> = _cacheSizeBytes.asStateFlow()

    private val _isClearingCache = MutableStateFlow(false)
    val isClearingCache: StateFlow<Boolean> = _isClearingCache.asStateFlow()

    private val _cacheStatusRes = MutableStateFlow<Int?>(null)
    val cacheStatusRes: StateFlow<Int?> = _cacheStatusRes.asStateFlow()

    private val _updateState = MutableStateFlow<UpdateUiState>(UpdateUiState.Idle)
    val updateState: StateFlow<UpdateUiState> = _updateState.asStateFlow()

    private var previewJob: Job? = null
    private var diagnosticsJob: Job? = null
    private var cacheSizeJob: Job? = null
    private var updateJob: Job? = null
    private var lastDiagnosticsCredentials: ImmichCredentials? = activeProfile.value?.credentials
    private var errorCounter = 0

    init {
        viewModelScope.launch {
            activeProfile.collect { profile ->
                val nextCreds = profile?.credentials
                if (nextCreds != lastDiagnosticsCredentials) {
                    lastDiagnosticsCredentials = nextCreds
                    diagnosticsJob?.cancel()
                    diagnosticsJob = null
                    _diagnosticsState.value = DiagnosticsUiState.Idle
                }
            }
        }
    }

    fun avatarFile(profileId: String): File? = sessionManager.avatarFile(profileId)

    fun setTheme(theme: AppTheme) {
        savePreference("theme") { repository.setTheme(theme) }
    }

    fun togglePhotoQuality() {
        savePreference("photo quality") {
            repository.updateViewerPreferences { current ->
                val next = if (current.photoQuality == PhotoQuality.Preview) {
                    PhotoQuality.Fullsize
                } else {
                    PhotoQuality.Preview
                }
                current.copy(photoQuality = next)
            }
        }
    }

    fun toggleAutoPlayLivePhotos() {
        savePreference("live photo auto-play") {
            repository.updateViewerPreferences { it.copy(autoPlayLivePhotos = !it.autoPlayLivePhotos) }
        }
    }

    fun cycleSlideshowInterval() {
        savePreference("slideshow interval") {
            repository.updateSlideshowPreferences { current ->
                current.copy(intervalSeconds = nextInterval(current.intervalSeconds))
            }
        }
    }

    fun toggleSlideshowShuffle() {
        savePreference("slideshow shuffle") {
            repository.updateSlideshowPreferences { it.copy(shuffle = !it.shuffle) }
        }
    }

    fun toggleSlideshowKenBurns() {
        savePreference("slideshow ken burns") {
            repository.updateSlideshowPreferences { it.copy(kenBurns = !it.kenBurns) }
        }
    }

    fun toggleSlideshowCaption() {
        savePreference("slideshow caption") {
            repository.updateSlideshowPreferences { it.copy(showCaption = !it.showCaption) }
        }
    }

    fun toggleSlideshowClock() {
        savePreference("slideshow clock") {
            repository.updateSlideshowPreferences { it.copy(showClock = !it.showClock) }
        }
    }

    /**
     * Toggles the TV screensaver for the currently active profile. If screensaver was enabled for
     * another profile, switches authorization to the active profile instead of silently turning it off.
     */
    fun toggleScreensaverForActiveProfile() {
        val profile = activeProfile.value ?: return
        savePreference("screensaver enable") {
            repository.updateScreensaverPreferences { current ->
                if (current.enabled && current.profileId == profile.id) {
                    current.copy(enabled = false, allowWhenPinLocked = false)
                } else {
                    current.copy(
                        enabled = true,
                        profileId = profile.id,
                        // Always start safe when enabling or switching profiles; PIN opt-in is separate.
                        allowWhenPinLocked = false
                    )
                }
            }
        }
    }

    fun toggleAllowScreensaverWhenPinLocked() {
        val profile = activeProfile.value ?: return
        savePreference("screensaver PIN allowance") {
            repository.updateScreensaverPreferences { current ->
                if (current.profileId != profile.id || !current.enabled) {
                    current
                } else {
                    current.copy(allowWhenPinLocked = !current.allowWhenPinLocked)
                }
            }
        }
    }

    fun cycleScreensaverSource() {
        updateOwnedScreensaverPreferences("screensaver source") { current ->
            val entries = ScreensaverSource.entries
            val next = entries[(entries.indexOf(current.source) + 1) % entries.size]
            current.copy(source = next)
        }
    }

    fun cycleScreensaverInterval() {
        updateOwnedScreensaverPreferences("screensaver interval") { current ->
            current.copy(intervalSeconds = nextInterval(current.intervalSeconds))
        }
    }

    fun toggleScreensaverKenBurns() {
        updateOwnedScreensaverPreferences("screensaver ken burns") { it.copy(kenBurns = !it.kenBurns) }
    }

    fun toggleScreensaverClock() {
        updateOwnedScreensaverPreferences("screensaver clock") { it.copy(showClock = !it.showClock) }
    }

    fun toggleScreensaverCaption() {
        updateOwnedScreensaverPreferences("screensaver caption") { it.copy(showCaption = !it.showCaption) }
    }

    private fun updateOwnedScreensaverPreferences(
        label: String,
        transform: (ScreensaverPreferences) -> ScreensaverPreferences
    ) {
        val currentProfileId = activeProfile.value?.id
        savePreference(label) {
            repository.updateScreensaverPreferences { current ->
                // Never allow another profile to alter or widen an active screensaver bound to someone else.
                if (current.enabled && current.profileId != null && current.profileId != currentProfileId) {
                    current
                } else {
                    transform(current)
                }
            }
        }
    }

    fun startScreensaverPreview() {
        val profile = activeProfile.value ?: return
        previewJob?.cancel()
        _screensaverPreview.value = ScreensaverUiState.Loading
        previewJob = viewModelScope.launch {
            val prefs = screensaverPreferences.value
            val quality = viewerPreferences.value.photoQuality
            _screensaverPreview.value = when (
                val result = screensaverFeedLoader.loadSlidesForProfile(profile, prefs, quality)
            ) {
                is ScreensaverFeedResult.Ready -> ScreensaverUiState.Playing(result.slides, result.preferences)
                ScreensaverFeedResult.Empty -> ScreensaverUiState.Message(R.string.screensaver_empty_hint)
                ScreensaverFeedResult.PinLocked -> ScreensaverUiState.Message(R.string.screensaver_pin_locked_hint)
                ScreensaverFeedResult.Disabled -> ScreensaverUiState.Message(R.string.screensaver_disabled_hint)
                ScreensaverFeedResult.Error -> ScreensaverUiState.Message(R.string.screensaver_error_hint)
            }
        }
    }

    fun stopScreensaverPreview() {
        previewJob?.cancel()
        previewJob = null
        _screensaverPreview.value = null
    }

    fun addActiveProfileCustomHeader(name: String, value: String): CustomHeaderError? {
        val profile = activeProfile.value ?: return CustomHeaderError.EmptyName
        val existing = profile.credentials.customHeaders
        val error = validateCustomHeader(name, value, existing.map { it.name })
        if (error != null) return error
        val entry = CustomHeader(name = name.trim(), value = value.trim())
        savePreference("custom headers") {
            val updated = sessionManager.updateCustomHeaders(profile.id) { current ->
                if (validateCustomHeader(entry.name, entry.value, current.map { it.name }) == null) {
                    current + entry
                } else {
                    current
                }
            }
            if (updated) {
                _pinStatusRes.value = R.string.custom_headers_saved
            }
        }
        return null
    }

    fun removeActiveProfileCustomHeader(name: String) {
        val profile = activeProfile.value ?: return
        savePreference("custom headers") {
            val updated = sessionManager.updateCustomHeaders(profile.id) { current ->
                current.filterNot { it.name.equals(name, ignoreCase = true) }
            }
            if (updated) {
                _pinStatusRes.value = R.string.custom_headers_saved
            }
        }
    }

    fun runConnectionDiagnostics() {
        if (_diagnosticsState.value is DiagnosticsUiState.Testing) return
        val profile = activeProfile.value ?: return
        val expectedCredentials = profile.credentials
        diagnosticsJob?.cancel()
        _diagnosticsState.value = DiagnosticsUiState.Testing
        diagnosticsJob = viewModelScope.launch {
            val result = diagnosticsRunner.run(profile)
            if (activeProfile.value?.credentials == expectedCredentials) {
                _diagnosticsState.value = DiagnosticsUiState.Completed(result)
            }
        }
    }

    fun refreshCacheSize() {
        if (_isClearingCache.value) return
        cacheSizeJob?.cancel()
        cacheSizeJob = viewModelScope.launch {
            try {
                val size = mediaCacheManager.diskCacheSizeBytes()
                if (!_isClearingCache.value) {
                    _cacheSizeBytes.value = size
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "Couldn't read cache size", e)
            }
        }
    }

    fun clearPhotoCache() {
        if (!_isClearingCache.compareAndSet(expect = false, update = true)) return
        cacheSizeJob?.cancel()
        cacheSizeJob = null
        _cacheStatusRes.value = null
        viewModelScope.launch {
            try {
                mediaCacheManager.clearCaches()
                _cacheSizeBytes.value = mediaCacheManager.diskCacheSizeBytes()
                _cacheStatusRes.value = R.string.settings_cache_cleared
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "Couldn't clear photo cache", e)
            } finally {
                _isClearingCache.value = false
            }
        }
    }

    fun checkForUpdates() {
        if (!isUpdateCheckEnabled || _updateState.value is UpdateUiState.Checking) return
        updateJob?.cancel()
        _updateState.value = UpdateUiState.Checking
        updateJob = viewModelScope.launch {
            val result = updateChecker.checkForUpdate(appVersionName)
            _updateState.value = UpdateUiState.Completed(result)
        }
    }

    fun onSetPinClick() {
        if (_isBusy.value) return
        val profile = activeProfile.value ?: return
        _pinStatusRes.value = null
        _pinDialog.value = SettingsPinDialog.SetNew(profile, isChange = false)
    }

    fun onChangePinClick() {
        if (_isBusy.value) return
        val profile = activeProfile.value ?: return
        _pinStatusRes.value = null
        if (profile.hasPin) {
            openVerifyDialog(profile, SettingsPinAction.Change)
        } else {
            _pinDialog.value = SettingsPinDialog.SetNew(profile, isChange = false)
        }
    }

    fun onRemovePinClick() {
        if (_isBusy.value) return
        val profile = activeProfile.value ?: return
        if (!profile.hasPin) return
        _pinStatusRes.value = null
        openVerifyDialog(profile, SettingsPinAction.Remove)
    }

    fun onCurrentPinSubmitted(pin: String) {
        val current = _pinDialog.value as? SettingsPinDialog.VerifyCurrent ?: return
        if (!_isBusy.compareAndSet(expect = false, update = true)) return
        viewModelScope.launch {
            try {
                when (val result = sessionManager.verifyPin(current.profile.id, pin)) {
                    PinVerificationResult.Verified -> when (current.action) {
                        SettingsPinAction.Change -> {
                            _pinDialog.value = SettingsPinDialog.SetNew(current.profile, isChange = true)
                        }
                        SettingsPinAction.Remove -> {
                            sessionManager.clearPin(current.profile.id)
                            _pinDialog.value = null
                            _pinStatusRes.value = R.string.pin_removed
                        }
                    }
                    is PinVerificationResult.Incorrect,
                    is PinVerificationResult.LockedOut -> {
                        errorCounter++
                        _pinDialog.value = current.copy(error = PinPromptError(result, errorCounter))
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "PIN action failed", e)
                _pinDialog.value = null
            } finally {
                _isBusy.value = false
            }
        }
    }

    fun onNewPinConfirmed(pin: String) {
        val current = _pinDialog.value as? SettingsPinDialog.SetNew ?: return
        if (!_isBusy.compareAndSet(expect = false, update = true)) return
        viewModelScope.launch {
            try {
                sessionManager.setPin(current.profile.id, pin)
                _pinDialog.value = null
                _pinStatusRes.value = if (current.isChange) R.string.pin_updated else R.string.pin_saved
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "Couldn't save PIN", e)
                _pinDialog.value = null
            } finally {
                _isBusy.value = false
            }
        }
    }

    fun onLockoutExpired() {
        val current = _pinDialog.value as? SettingsPinDialog.VerifyCurrent ?: return
        if (current.error?.result is PinVerificationResult.LockedOut) {
            _pinDialog.value = current.copy(error = null)
        }
    }

    fun dismissPinDialog() {
        if (!_isBusy.value) _pinDialog.value = null
    }

    fun clearPinStatus() {
        _pinStatusRes.value = null
    }

    private fun savePreference(label: String, action: suspend () -> Unit) {
        viewModelScope.launch {
            try {
                action()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "Couldn't save $label", e)
            }
        }
    }

    private fun nextInterval(currentSeconds: Int): Int {
        val intervals = SlideshowPreferences.SupportedIntervals
        val index = intervals.indexOf(currentSeconds)
        return intervals[(index + 1) % intervals.size]
    }

    private fun openVerifyDialog(profile: UserProfile, action: SettingsPinAction) {
        val lockedSeconds = sessionManager.lockoutRemainingSeconds(profile.id)
        val initialError = if (lockedSeconds > 0) {
            errorCounter++
            PinPromptError(PinVerificationResult.LockedOut(lockedSeconds), errorCounter)
        } else {
            null
        }
        _pinDialog.value = SettingsPinDialog.VerifyCurrent(profile, action, initialError)
    }

    private companion object {
        const val TAG = "SettingsViewModel"
    }
}
