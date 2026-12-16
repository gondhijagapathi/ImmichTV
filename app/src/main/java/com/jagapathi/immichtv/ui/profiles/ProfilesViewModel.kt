package com.jagapathi.immichtv.ui.profiles

import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.jagapathi.immichtv.data.PinVerificationResult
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

enum class PinPurpose {
    Unlock,
    ChangePin,
    RemovePin,
    RemoveProfile
}

sealed interface ProfilesDialog {
    data class ManageActions(val profile: UserProfile) : ProfilesDialog
    data class VerifyPin(
        val profile: UserProfile,
        val purpose: PinPurpose,
        val error: PinPromptError? = null
    ) : ProfilesDialog
    data class SetPin(val profile: UserProfile) : ProfilesDialog
    data class ConfirmRemove(val profile: UserProfile) : ProfilesDialog
}

sealed interface ProfilesEvent {
    data class OpenProfile(val profileId: String) : ProfilesEvent
    data class ForgotPin(val profile: UserProfile) : ProfilesEvent
    /** The active profile was removed while other profiles remain; drop any prior Main screen. */
    data object ActiveProfileRemoved : ProfilesEvent
    /** The last remaining profile was removed; return to the sign-in screen. */
    data object AllProfilesRemoved : ProfilesEvent
}

@HiltViewModel
class ProfilesViewModel @Inject constructor(
    private val sessionManager: ProfileSessionManager
) : ViewModel() {

    val profiles: StateFlow<List<UserProfile>> = sessionManager.profiles
    val activeProfile: StateFlow<UserProfile?> = sessionManager.activeProfile
    val avatarVersions: StateFlow<Map<String, Long>> = sessionManager.avatarVersions

    private val _isManaging = MutableStateFlow(false)
    val isManaging: StateFlow<Boolean> = _isManaging.asStateFlow()

    private val _dialog = MutableStateFlow<ProfilesDialog?>(null)
    val dialog: StateFlow<ProfilesDialog?> = _dialog.asStateFlow()

    private val _isBusy = MutableStateFlow(false)
    val isBusy: StateFlow<Boolean> = _isBusy.asStateFlow()

    private val _event = MutableStateFlow<ProfilesEvent?>(null)
    val event: StateFlow<ProfilesEvent?> = _event.asStateFlow()

    private var errorCounter = 0

    init {
        viewModelScope.launch {
            sessionManager.pruneOrphanedAvatars()
        }
    }

    fun avatarFile(profileId: String): File? = sessionManager.avatarFile(profileId)

    /** Server URL to pre-fill when adding another profile on the same household server. */
    fun preferredServerUrl(): String? =
        activeProfile.value?.credentials?.serverUrl ?: profiles.value.lastOrNull()?.credentials?.serverUrl

    fun toggleManageMode(enabled: Boolean) {
        if (_isBusy.value) return
        _isManaging.value = enabled
        _dialog.value = null
    }

    fun onProfileClick(profile: UserProfile) {
        if (_isBusy.value) return
        if (_isManaging.value) {
            _dialog.value = ProfilesDialog.ManageActions(profile)
            return
        }
        if (profile.hasPin) {
            openPinPrompt(profile, PinPurpose.Unlock)
        } else {
            activateProfile(profile.id)
        }
    }

    fun onSetPinClick(profile: UserProfile) {
        if (_isBusy.value) return
        _dialog.value = ProfilesDialog.SetPin(profile)
    }

    fun onChangePinClick(profile: UserProfile) {
        if (_isBusy.value) return
        if (profile.hasPin) {
            openPinPrompt(profile, PinPurpose.ChangePin)
        } else {
            _dialog.value = ProfilesDialog.SetPin(profile)
        }
    }

    fun onRemovePinClick(profile: UserProfile) {
        if (_isBusy.value) return
        if (!profile.hasPin) {
            _dialog.value = null
            return
        }
        openPinPrompt(profile, PinPurpose.RemovePin)
    }

    fun onRemoveProfileClick(profile: UserProfile) {
        if (_isBusy.value) return
        if (profile.hasPin) {
            openPinPrompt(profile, PinPurpose.RemoveProfile)
        } else {
            _dialog.value = ProfilesDialog.ConfirmRemove(profile)
        }
    }

    fun onPinSubmitted(pin: String) {
        val current = _dialog.value as? ProfilesDialog.VerifyPin ?: return
        if (!_isBusy.compareAndSet(expect = false, update = true)) return
        viewModelScope.launch {
            try {
                when (val result = sessionManager.verifyPin(current.profile.id, pin)) {
                    PinVerificationResult.Verified -> handlePinVerified(current.profile, current.purpose)
                    is PinVerificationResult.Incorrect,
                    is PinVerificationResult.LockedOut -> {
                        errorCounter++
                        _dialog.value = current.copy(error = PinPromptError(result, errorCounter))
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "PIN action failed", e)
                _dialog.value = null
            } finally {
                _isBusy.value = false
            }
        }
    }

    fun onLockoutExpired() {
        val current = _dialog.value as? ProfilesDialog.VerifyPin ?: return
        if (current.error?.result is PinVerificationResult.LockedOut) {
            _dialog.value = current.copy(error = null)
        }
    }

    fun onNewPinConfirmed(pin: String) {
        val current = _dialog.value as? ProfilesDialog.SetPin ?: return
        if (!_isBusy.compareAndSet(expect = false, update = true)) return
        viewModelScope.launch {
            try {
                sessionManager.setPin(current.profile.id, pin)
                _dialog.value = null
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "Couldn't save PIN", e)
                _dialog.value = null
            } finally {
                _isBusy.value = false
            }
        }
    }

    fun onConfirmRemoveProfile() {
        val current = _dialog.value as? ProfilesDialog.ConfirmRemove ?: return
        if (!_isBusy.compareAndSet(expect = false, update = true)) return
        val wasActive = activeProfile.value?.id == current.profile.id
        viewModelScope.launch {
            try {
                val hasRemaining = sessionManager.signOutProfile(current.profile.id)
                _dialog.value = null
                when {
                    !hasRemaining -> {
                        _isManaging.value = false
                        _event.value = ProfilesEvent.AllProfilesRemoved
                    }
                    wasActive -> _event.value = ProfilesEvent.ActiveProfileRemoved
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "Couldn't remove profile", e)
                _dialog.value = null
            } finally {
                _isBusy.value = false
            }
        }
    }

    fun onForgotPin(profile: UserProfile) {
        if (_isBusy.value) return
        _dialog.value = null
        _event.value = ProfilesEvent.ForgotPin(profile)
    }

    fun dismissDialog() {
        if (!_isBusy.value) _dialog.value = null
    }

    fun consumeEvent() {
        _event.value = null
    }

    private suspend fun handlePinVerified(profile: UserProfile, purpose: PinPurpose) {
        when (purpose) {
            PinPurpose.Unlock -> {
                val switched = sessionManager.switchToProfile(profile.id)
                _dialog.value = null
                if (switched) _event.value = ProfilesEvent.OpenProfile(profile.id)
            }
            PinPurpose.ChangePin -> _dialog.value = ProfilesDialog.SetPin(profile)
            PinPurpose.RemovePin -> {
                sessionManager.clearPin(profile.id)
                _dialog.value = null
            }
            PinPurpose.RemoveProfile -> _dialog.value = ProfilesDialog.ConfirmRemove(profile)
        }
    }

    private fun activateProfile(profileId: String) {
        if (!_isBusy.compareAndSet(expect = false, update = true)) return
        viewModelScope.launch {
            try {
                if (sessionManager.switchToProfile(profileId)) {
                    _event.value = ProfilesEvent.OpenProfile(profileId)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "Couldn't switch profile", e)
            } finally {
                _isBusy.value = false
            }
        }
    }

    private fun openPinPrompt(profile: UserProfile, purpose: PinPurpose) {
        val lockedSeconds = sessionManager.lockoutRemainingSeconds(profile.id)
        val initialError = if (lockedSeconds > 0) {
            errorCounter++
            PinPromptError(PinVerificationResult.LockedOut(lockedSeconds), errorCounter)
        } else {
            null
        }
        _dialog.value = ProfilesDialog.VerifyPin(profile, purpose, initialError)
    }

    private companion object {
        const val TAG = "ProfilesViewModel"
    }
}
