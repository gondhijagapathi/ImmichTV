package com.jagapathi.immichtv.ui.auth

import android.Manifest
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.OutputTransformation
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.OutlinedTextField
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.tv.material3.Button
import androidx.tv.material3.ExperimentalTvMaterial3Api
import androidx.tv.material3.LocalContentColor
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import com.jagapathi.immichtv.R
import com.jagapathi.immichtv.network.needsLocalNetworkPermission
import com.jagapathi.immichtv.ui.components.asString
import com.jagapathi.immichtv.ui.components.tryRequestFocus

@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
fun AuthScreen(
    viewModel: AuthViewModel,
    onLoginSuccess: (profileId: String) -> Unit
) {
    val serverUrl by viewModel.serverUrl.collectAsStateWithLifecycle()
    val email by viewModel.email.collectAsStateWithLifecycle()
    val password by viewModel.password.collectAsStateWithLifecycle()
    val errorMessage by viewModel.errorMessage.collectAsStateWithLifecycle()
    val isLoading by viewModel.isLoading.collectAsStateWithLifecycle()
    val loginSuccessProfileId by viewModel.loginSuccessProfileId.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val localNetworkPermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) {
        viewModel.login()
    }
    val serverUrlFocusRequester = remember { FocusRequester() }
    val emailFocusRequester = remember { FocusRequester() }
    val passwordFocusRequester = remember { FocusRequester() }

    LaunchedEffect(Unit) {
        val target = when {
            serverUrl.isBlank() -> serverUrlFocusRequester
            email.isBlank() -> emailFocusRequester
            else -> passwordFocusRequester
        }
        target.tryRequestFocus()
    }

    LaunchedEffect(loginSuccessProfileId) {
        val profileId = loginSuccessProfileId ?: return@LaunchedEffect
        viewModel.resetLoginSuccessEvent()
        onLoginSuccess(profileId)
    }

    val submitLogin = {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.CINNAMON_BUN &&
            context.needsLocalNetworkPermission(serverUrl)
        ) {
            localNetworkPermissionLauncher.launch(Manifest.permission.ACCESS_LOCAL_NETWORK)
        } else {
            viewModel.login()
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 48.dp, vertical = 24.dp),
        contentAlignment = Alignment.Center
    ) {
        Column(
            modifier = Modifier
                .widthIn(max = 460.dp)
                .fillMaxWidth(),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Image(
                    painter = painterResource(R.drawable.ic_launcher_foreground),
                    contentDescription = null,
                    modifier = Modifier.size(56.dp)
                )
                Text(
                    text = stringResource(R.string.app_name),
                    style = MaterialTheme.typography.headlineMedium
                )
            }
            Spacer(modifier = Modifier.height(4.dp))
            val subtitle = when {
                !viewModel.resetPinForName.isNullOrBlank() ->
                    stringResource(R.string.auth_subtitle_reset_pin, viewModel.resetPinForName)
                viewModel.isReauthenticating && !viewModel.reauthForName.isNullOrBlank() ->
                    stringResource(R.string.auth_subtitle_reauth, viewModel.reauthForName)
                viewModel.isReauthenticating -> stringResource(R.string.auth_subtitle_reauth_generic)
                viewModel.isAddingProfile -> stringResource(R.string.auth_subtitle_add)
                else -> stringResource(R.string.auth_subtitle)
            }
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center
            )

            Spacer(modifier = Modifier.height(20.dp))

            TvTextField(
                value = serverUrl,
                onValueChange = viewModel::onServerUrlChange,
                label = stringResource(R.string.auth_server_url),
                placeholder = stringResource(R.string.auth_server_url_placeholder),
                enabled = !isLoading,
                keyboardOptions = KeyboardOptions(
                    autoCorrectEnabled = false,
                    keyboardType = KeyboardType.Uri,
                    imeAction = ImeAction.Next
                ),
                modifier = Modifier.focusRequester(serverUrlFocusRequester)
            )

            Spacer(modifier = Modifier.height(12.dp))

            TvTextField(
                value = email,
                onValueChange = viewModel::onEmailChange,
                label = stringResource(R.string.auth_email),
                placeholder = stringResource(R.string.auth_email_placeholder),
                enabled = !isLoading,
                keyboardOptions = KeyboardOptions(
                    autoCorrectEnabled = false,
                    keyboardType = KeyboardType.Email,
                    imeAction = ImeAction.Next
                ),
                modifier = Modifier.focusRequester(emailFocusRequester)
            )

            Spacer(modifier = Modifier.height(12.dp))

            TvTextField(
                value = password,
                onValueChange = viewModel::onPasswordChange,
                label = stringResource(R.string.auth_password),
                enabled = !isLoading,
                outputTransformation = PasswordOutputTransformation,
                keyboardOptions = KeyboardOptions(
                    autoCorrectEnabled = false,
                    keyboardType = KeyboardType.Password,
                    imeAction = ImeAction.Done
                ),
                hideKeyboardOnDone = true,
                modifier = Modifier.focusRequester(passwordFocusRequester)
            )

            Spacer(modifier = Modifier.height(20.dp))

            Button(
                onClick = submitLogin,
                modifier = Modifier.fillMaxWidth(),
                enabled = !isLoading
            ) {
                Box(modifier = Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                    if (isLoading) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(22.dp),
                            color = LocalContentColor.current,
                            strokeWidth = 2.dp
                        )
                    } else {
                        Text(stringResource(R.string.auth_sign_in))
                    }
                }
            }

            errorMessage?.let { message ->
                Spacer(modifier = Modifier.height(16.dp))
                Text(
                    text = message.asString(),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.error,
                    textAlign = TextAlign.Center
                )
            }
        }
    }
}

/**
 * A text field that can be focused with the D-pad without popping up the on-screen keyboard,
 * which would otherwise cover half the screen every time focus passes through. Pressing OK
 * starts editing, or reopens the keyboard if it was closed; the keyboard's Next/Done action or
 * moving focus away stops it.
 *
 * Up and Down always move focus to the next field or button. Otherwise the text field takes them
 * to move its cursor, which traps focus in the field on remotes that Compose doesn't recognise
 * as a D-pad.
 */
@Composable
private fun TvTextField(
    value: String,
    onValueChange: (String) -> Unit,
    label: String,
    keyboardOptions: KeyboardOptions,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    placeholder: String? = null,
    outputTransformation: OutputTransformation? = null,
    hideKeyboardOnDone: Boolean = false
) {
    val textFieldState = rememberTextFieldState(initialText = value)
    val currentValue by rememberUpdatedState(value)
    val currentOnValueChange by rememberUpdatedState(onValueChange)
    var isEditing by remember { mutableStateOf(false) }
    val focusManager = LocalFocusManager.current
    val keyboardController = LocalSoftwareKeyboardController.current

    LaunchedEffect(textFieldState) {
        snapshotFlow { textFieldState.text.toString() }.collect { text ->
            if (text != currentValue) currentOnValueChange(text)
        }
    }
    LaunchedEffect(value) {
        if (textFieldState.text.toString() != value) {
            textFieldState.setTextAndPlaceCursorAtEnd(value)
        }
    }
    LaunchedEffect(enabled) {
        if (!enabled) isEditing = false
    }
    LaunchedEffect(isEditing) {
        if (isEditing) keyboardController?.show()
    }

    OutlinedTextField(
        state = textFieldState,
        enabled = enabled,
        readOnly = !isEditing,
        label = { androidx.compose.material3.Text(label) },
        placeholder = placeholder?.let { { androidx.compose.material3.Text(it) } },
        modifier = modifier
            .fillMaxWidth()
            .onFocusChanged { if (!it.hasFocus) isEditing = false }
            .onPreviewKeyEvent { event ->
                val isConfirm = event.key == Key.DirectionCenter || event.key == Key.Enter ||
                    event.key == Key.NumPadEnter
                val verticalMove = when (event.key) {
                    Key.DirectionUp -> FocusDirection.Up
                    Key.DirectionDown -> FocusDirection.Down
                    else -> null
                }
                when {
                    verticalMove != null -> {
                        if (event.type == KeyEventType.KeyDown) focusManager.moveFocus(verticalMove)
                        true
                    }
                    !enabled && isConfirm -> true
                    !isEditing && isConfirm -> {
                        if (event.type == KeyEventType.KeyUp) isEditing = true
                        true
                    }
                    // Brings the keyboard back after it was closed with Back.
                    event.key == Key.DirectionCenter -> {
                        if (event.type == KeyEventType.KeyUp) keyboardController?.show()
                        true
                    }
                    else -> false
                }
            },
        lineLimits = TextFieldLineLimits.SingleLine,
        outputTransformation = outputTransformation,
        keyboardOptions = keyboardOptions,
        onKeyboardAction = {
            isEditing = false
            if (hideKeyboardOnDone) keyboardController?.hide()
            focusManager.moveFocus(FocusDirection.Down)
        }
    )
}

private val PasswordOutputTransformation = OutputTransformation {
    if (length > 0) replace(0, length, "\u2022".repeat(length))
}
