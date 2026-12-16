package com.jagapathi.immichtv.ui.settings

import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.jagapathi.immichtv.R
import com.jagapathi.immichtv.data.AppTheme
import com.jagapathi.immichtv.data.PinVerificationResult
import com.jagapathi.immichtv.data.PreferenceRepository
import com.jagapathi.immichtv.data.ProfileSessionManager
import com.jagapathi.immichtv.model.UserProfile
import com.jagapathi.immichtv.ui.components.PinPromptError
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CancellationException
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
    private val sessionManager: ProfileSessionManager
) : ViewModel() {

    val currentTheme: StateFlow<AppTheme> = repository.theme
    val activeProfile: StateFlow<UserProfile?> = sessionManager.activeProfile
    val avatarVersions: StateFlow<Map<String, Long>> = sessionManager.avatarVersions

    private val _pinDialog = MutableStateFlow<SettingsPinDialog?>(null)
    val pinDialog: StateFlow<SettingsPinDialog?> = _pinDialog.asStateFlow()

    private val _isBusy = MutableStateFlow(false)
    val isBusy: StateFlow<Boolean> = _isBusy.asStateFlow()

    private val _pinStatusRes = MutableStateFlow<Int?>(null)
    val pinStatusRes: StateFlow<Int?> = _pinStatusRes.asStateFlow()

    private var errorCounter = 0

    fun avatarFile(profileId: String): File? = sessionManager.avatarFile(profileId)

    fun setTheme(theme: AppTheme) {
        viewModelScope.launch {
            try {
                repository.setTheme(theme)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "Couldn't save theme", e)
            }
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
