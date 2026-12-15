package com.jagapathi.immichtv.ui.auth

import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.jagapathi.immichtv.data.PreferenceRepository
import com.jagapathi.immichtv.model.ImmichCredentials
import com.jagapathi.immichtv.model.UserProfile
import com.jagapathi.immichtv.network.ImmichApiService
import com.jagapathi.immichtv.network.normalizeServerUrl
import com.jagapathi.immichtv.network.toUserMessage
import dagger.hilt.android.lifecycle.HiltViewModel
import io.ktor.client.plugins.ClientRequestException
import io.ktor.client.statement.bodyAsText
import io.ktor.http.HttpStatusCode
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import javax.inject.Inject

@HiltViewModel
class AuthViewModel @Inject constructor(
    private val repository: PreferenceRepository,
    private val apiService: ImmichApiService
) : ViewModel() {
    private val _serverUrl = MutableStateFlow("")
    val serverUrl = _serverUrl.asStateFlow()

    private val _email = MutableStateFlow("")
    val email = _email.asStateFlow()

    private val _password = MutableStateFlow("")
    val password = _password.asStateFlow()

    private val _errorMessage = MutableStateFlow<String?>(null)
    val errorMessage = _errorMessage.asStateFlow()

    private val _isLoading = MutableStateFlow(false)
    val isLoading = _isLoading.asStateFlow()

    private val _loginSuccessEvent = MutableStateFlow(false)
    val loginSuccessEvent = _loginSuccessEvent.asStateFlow()

    fun resetLoginSuccessEvent() {
        _loginSuccessEvent.value = false
    }

    fun onServerUrlChange(url: String) {
        _serverUrl.value = url
        _errorMessage.value = null
    }

    fun onEmailChange(email: String) {
        _email.value = email
        _errorMessage.value = null
    }

    fun onPasswordChange(password: String) {
        _password.value = password
        _errorMessage.value = null
    }

    fun login() {
        viewModelScope.launch {
            val serverUrl = normalizeServerUrl(_serverUrl.value)
                ?: return@launch showError("Enter the full server address, starting with http:// or https://")
            val email = _email.value.trim()
            if (email.isEmpty() || '@' !in email) {
                return@launch showError("Enter a valid email address.")
            }
            val password = _password.value
            if (password.isEmpty()) {
                return@launch showError("Enter your password.")
            }

            if (!_isLoading.compareAndSet(expect = false, update = true)) return@launch
            _errorMessage.value = null
            try {
                val session = apiService.login(serverUrl, email, password)
                val user = apiService.getUserMe(serverUrl, session.accessToken)
                val profile = UserProfile(
                    id = user.id,
                    name = user.name?.ifBlank { null } ?: user.email?.ifBlank { null } ?: "Immich User",
                    profilePictureUrl = user.profileImagePath?.takeIf { it.isNotBlank() }
                        ?.let { apiService.getProfileImageUrl(user.id, serverUrl, user.profileChangedAt) },
                    credentials = ImmichCredentials(serverUrl, session.accessToken)
                )
                repository.saveProfile(profile, setActive = true)
                _password.value = ""
                _loginSuccessEvent.value = true
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "Login failed", e)
                showError(loginErrorMessage(e))
            } finally {
                _isLoading.value = false
            }
        }
    }

    private suspend fun loginErrorMessage(error: Exception): String {
        if (error is ClientRequestException && error.response.status == HttpStatusCode.Unauthorized) {
            val body = runCatching { error.response.bodyAsText() }.getOrNull().orEmpty()
            return if ("disabled" in body.lowercase()) {
                "Password login is disabled on this server."
            } else {
                "Incorrect email or password."
            }
        }
        return error.toUserMessage()
    }

    private fun showError(message: String) {
        _errorMessage.value = message
    }

    private companion object {
        const val TAG = "AuthViewModel"
    }
}
