package com.jagapathi.immichtv.ui.main

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.jagapathi.immichtv.data.ProfileSessionManager
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.io.File
import javax.inject.Inject

data class LogoutEvent(val hasRemainingProfiles: Boolean)

@HiltViewModel
class MainViewModel @Inject constructor(
    private val sessionManager: ProfileSessionManager
) : ViewModel() {
    val activeProfile = sessionManager.activeProfile
    val profiles = sessionManager.profiles
    val avatarVersions = sessionManager.avatarVersions

    private val _logoutEvent = MutableStateFlow<LogoutEvent?>(null)
    val logoutEvent = _logoutEvent.asStateFlow()

    private val isLoggingOut = MutableStateFlow(false)

    init {
        viewModelScope.launch {
            activeProfile.value?.id?.let { sessionManager.refreshProfile(it) }
        }
    }

    fun avatarFile(profileId: String): File? = sessionManager.avatarFile(profileId)

    fun logout() {
        val profileId = activeProfile.value?.id ?: return
        if (!isLoggingOut.compareAndSet(expect = false, update = true)) return
        viewModelScope.launch {
            try {
                val hasRemaining = sessionManager.signOutProfile(profileId)
                _logoutEvent.value = LogoutEvent(hasRemaining)
            } finally {
                isLoggingOut.value = false
            }
        }
    }

    fun resetLogoutEvent() {
        _logoutEvent.value = null
    }
}
