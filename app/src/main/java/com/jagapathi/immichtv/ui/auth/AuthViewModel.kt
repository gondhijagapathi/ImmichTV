package com.jagapathi.immichtv.ui.auth

import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.jagapathi.immichtv.R
import com.jagapathi.immichtv.data.ProfileSessionManager
import com.jagapathi.immichtv.data.WrongResetAccountException
import com.jagapathi.immichtv.network.normalizeServerUrl
import com.jagapathi.immichtv.network.toUserMessage
import com.jagapathi.immichtv.ui.components.UiText
import com.jagapathi.immichtv.ui.navigation.Auth
import dagger.assisted.Assisted
import dagger.assisted.AssistedFactory
import dagger.assisted.AssistedInject
import dagger.hilt.android.lifecycle.HiltViewModel
import io.ktor.client.plugins.ClientRequestException
import io.ktor.client.statement.bodyAsText
import io.ktor.http.HttpStatusCode
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

@HiltViewModel(assistedFactory = AuthViewModel.Factory::class)
class AuthViewModel @AssistedInject constructor(
    @Assisted route: Auth,
    private val sessionManager: ProfileSessionManager
) : ViewModel() {

    @AssistedFactory
    interface Factory {
        fun create(route: Auth): AuthViewModel
    }

    val isAddingProfile: Boolean = sessionManager.profiles.value.isNotEmpty()
    val resetPinProfileId: String? = route.resetPinProfileId
    val resetPinForName: String? = route.resetPinForName
    val isReauthenticating: Boolean = route.isReauthenticating
    val reauthForName: String? = route.reauthForName

    private val _serverUrl = MutableStateFlow(route.prefillServerUrl.orEmpty())
    val serverUrl = _serverUrl.asStateFlow()

    private val _email = MutableStateFlow(route.prefillEmail.orEmpty())
    val email = _email.asStateFlow()

    private val _password = MutableStateFlow("")
    val password = _password.asStateFlow()

    private val _errorMessage = MutableStateFlow<UiText?>(null)
    val errorMessage = _errorMessage.asStateFlow()

    private val _isLoading = MutableStateFlow(false)
    val isLoading = _isLoading.asStateFlow()

    /** The saved profile's ID once sign-in succeeds. */
    private val _loginSuccessProfileId = MutableStateFlow<String?>(null)
    val loginSuccessProfileId = _loginSuccessProfileId.asStateFlow()

    fun resetLoginSuccessEvent() {
        _loginSuccessProfileId.value = null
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
                ?: return@launch showError(UiText(R.string.auth_error_invalid_server_url))
            val email = _email.value.trim()
            if (email.isEmpty() || '@' !in email) {
                return@launch showError(UiText(R.string.auth_error_invalid_email))
            }
            val password = _password.value
            if (password.isEmpty()) {
                return@launch showError(UiText(R.string.auth_error_empty_password))
            }

            if (!_isLoading.compareAndSet(expect = false, update = true)) return@launch
            _errorMessage.value = null
            var savedProfileId: String? = null
            var errorText: UiText? = null
            try {
                val saved = sessionManager.signIn(
                    serverUrl = serverUrl,
                    email = email,
                    password = password,
                    resetPinProfileId = resetPinProfileId
                )
                _password.value = ""
                savedProfileId = saved.id
            } catch (e: CancellationException) {
                throw e
            } catch (e: WrongResetAccountException) {
                errorText = UiText(R.string.auth_error_wrong_reset_account, e.expectedName)
            } catch (e: Exception) {
                Log.w(TAG, "Login failed", e)
                errorText = loginErrorMessage(e)
            } finally {
                _isLoading.value = false
            }
            if (savedProfileId != null) {
                _loginSuccessProfileId.value = savedProfileId
            } else if (errorText != null) {
                showError(errorText)
            }
        }
    }

    private suspend fun loginErrorMessage(error: Exception): UiText {
        if (error is ClientRequestException && error.response.status == HttpStatusCode.Unauthorized) {
            val body = try {
                error.response.bodyAsText()
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                ""
            }
            return if ("disabled" in body.lowercase()) {
                UiText(R.string.auth_error_password_login_disabled)
            } else {
                UiText(R.string.auth_error_invalid_credentials)
            }
        }
        return error.toUserMessage()
    }

    private fun showError(message: UiText) {
        _errorMessage.value = message
    }

    private companion object {
        const val TAG = "AuthViewModel"
    }
}
