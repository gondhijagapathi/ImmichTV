package com.jagapathi.immichtv.ui.main

import android.os.SystemClock
import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.jagapathi.immichtv.data.ProfileSessionManager
import com.jagapathi.immichtv.util.MonotonicClock
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.io.File
import javax.inject.Inject

data class LogoutEvent(val hasRemainingProfiles: Boolean)

@HiltViewModel
class MainViewModel @Inject constructor(
    private val sessionManager: ProfileSessionManager,
    private val clock: MonotonicClock = MonotonicClock(SystemClock::elapsedRealtime)
) : ViewModel() {
    val activeProfile = sessionManager.activeProfile
    val profiles = sessionManager.profiles
    val avatarVersions = sessionManager.avatarVersions

    private val _logoutEvent = MutableStateFlow<LogoutEvent?>(null)
    val logoutEvent = _logoutEvent.asStateFlow()

    private val _isLoggingOut = MutableStateFlow(false)
    val isLoggingOut = _isLoggingOut.asStateFlow()

    private val refreshLock = Any()
    private var profileRefreshJob: Job? = null
    private var lastProfileRefreshAtMillis: Long? = null

    internal val activeProfileRefreshJob: Job?
        get() = synchronized(refreshLock) { profileRefreshJob }

    init {
        refreshActiveProfile()
    }

    fun avatarFile(profileId: String): File? = sessionManager.avatarFile(profileId)

    fun refreshActiveProfile() {
        val profileId = activeProfile.value?.id ?: return
        val job = synchronized(refreshLock) {
            profileRefreshJob?.cancel()
            viewModelScope.launch(start = CoroutineStart.LAZY) {
                val self = currentCoroutineContext()[Job]
                try {
                    sessionManager.refreshProfile(profileId)
                    synchronized(refreshLock) {
                        if (profileRefreshJob === self) {
                            lastProfileRefreshAtMillis = clock.elapsedRealtimeMillis()
                            profileRefreshJob = null
                        }
                    }
                } finally {
                    synchronized(refreshLock) {
                        if (profileRefreshJob === self) profileRefreshJob = null
                    }
                }
            }.also { profileRefreshJob = it }
        }
        job.start()
    }

    fun refreshActiveProfileIfStale() {
        val shouldRefresh = synchronized(refreshLock) {
            if (profileRefreshJob?.isActive == true) return@synchronized false
            val last = lastProfileRefreshAtMillis
            last == null || clock.elapsedRealtimeMillis() - last >= MonotonicClock.STALE_REFRESH_MILLIS
        }
        if (shouldRefresh) refreshActiveProfile()
    }

    fun logout() {
        val profileId = activeProfile.value?.id ?: return
        if (!_isLoggingOut.compareAndSet(expect = false, update = true)) return
        viewModelScope.launch {
            try {
                val hasRemaining = sessionManager.signOutProfile(profileId)
                _logoutEvent.value = LogoutEvent(hasRemaining)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "Couldn't sign out profile", e)
            } finally {
                _isLoggingOut.value = false
            }
        }
    }

    fun resetLogoutEvent() {
        _logoutEvent.value = null
    }

    private companion object {
        const val TAG = "MainViewModel"
    }
}
