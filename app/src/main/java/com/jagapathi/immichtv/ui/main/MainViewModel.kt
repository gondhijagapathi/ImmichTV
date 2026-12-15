package com.jagapathi.immichtv.ui.main

import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import coil3.ImageLoader
import com.jagapathi.immichtv.data.PreferenceRepository
import com.jagapathi.immichtv.network.ImmichApiService
import com.jagapathi.immichtv.ui.timeline.clearThumbHashCache
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import javax.inject.Inject
import javax.inject.Provider

@HiltViewModel
class MainViewModel @Inject constructor(
    private val repository: PreferenceRepository,
    private val apiService: ImmichApiService,
    private val imageLoader: Provider<ImageLoader>
) : ViewModel() {
    val activeProfile = repository.activeProfile

    private val _logoutSuccessEvent = MutableStateFlow(false)
    val logoutSuccessEvent = _logoutSuccessEvent.asStateFlow()

    fun logout() {
        viewModelScope.launch {
            // Revoke the session on the server best-effort so an unreachable server never traps sign-out.
            val credentials = repository.activeProfile.value?.credentials
            if (credentials != null) {
                try {
                    withTimeoutOrNull(LOGOUT_TIMEOUT_MILLIS) {
                        apiService.logout(credentials.serverUrl, credentials.accessToken)
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Log.w(TAG, "Couldn't revoke session on server during sign-out", e)
                }
            }
            repository.clearCredentials()
            clearThumbHashCache()
            // Remove cached photos from memory and disk so they don't linger on a shared TV.
            try {
                val loader = imageLoader.get()
                loader.memoryCache?.clear()
                withContext(Dispatchers.IO) { loader.diskCache?.clear() }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "Couldn't clear image cache on sign-out", e)
            }
            _logoutSuccessEvent.value = true
        }
    }

    fun resetLogoutSuccessEvent() {
        _logoutSuccessEvent.value = false
    }

    private companion object {
        const val TAG = "MainViewModel"
        const val LOGOUT_TIMEOUT_MILLIS = 5_000L
    }
}
