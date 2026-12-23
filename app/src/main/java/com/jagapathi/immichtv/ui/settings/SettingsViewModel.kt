package com.jagapathi.immichtv.ui.settings

import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.jagapathi.immichtv.R
import com.jagapathi.immichtv.data.AppTheme
import com.jagapathi.immichtv.data.PhotoQuality
import com.jagapathi.immichtv.data.PinVerificationResult
import com.jagapathi.immichtv.data.PreferenceRepository
import com.jagapathi.immichtv.data.ProfileSessionManager
import com.jagapathi.immichtv.data.ScreensaverPreferences
import com.jagapathi.immichtv.data.ScreensaverSource
import com.jagapathi.immichtv.data.SlideshowPreferences
import com.jagapathi.immichtv.data.ViewerPreferences
import com.jagapathi.immichtv.model.UserProfile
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

@HiltViewModel
class SettingsViewModel @Inject constructor(
    private val repository: PreferenceRepository,
    private val sessionManager: ProfileSessionManager,
    private val screensaverFeedLoader: ScreensaverFeedLoader
) : ViewModel() {

    val currentTheme: StateFlow<AppTheme> = repository.theme
    val viewerPreferences: StateFlow<ViewerPreferences> = repository.viewerPreferences
    val slideshowPreferences: StateFlow<SlideshowPreferences> = repository.slideshowPreferences
    val screensaverPreferences: StateFlow<ScreensaverPreferences> = repository.screensaverPreferences
    val profiles: StateFlow<List<UserProfile>> = sessionManager.profiles
    val activeProfile: StateFlow<UserProfile?> = sessionManager.activeProfile
    val avatarVersions: StateFlow<Map<String, Long>> = sessionManager.avatarVersions

    private val _pinDialog = MutableStateFlow<SettingsPinDialog?>(null)
    val pinDialog: StateFlow<SettingsPinDialog?> = _pinDialog.asStateFlow()

    private val _isBusy = MutableStateFlow(false)
    val isBusy: StateFlow<Boolean> = _isBusy.asStateFlow()

    private val _pinStatusRes = MutableStateFlow<Int?>(null)
    val pinStatusRes: StateFlow<Int?> = _pinStatusRes.asStateFlow()

    private val _screensaverPreview = MutableStateFlow<ScreensaverUiState?>(null)
    internal val screensaverPreview: StateFlow<ScreensaverUiState?> = _screensaverPreview.asStateFlow()

    private var previewJob: Job? = null
    private var errorCounter = 0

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
