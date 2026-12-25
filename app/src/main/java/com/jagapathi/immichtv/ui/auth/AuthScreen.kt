package com.jagapathi.immichtv.ui.auth

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.OutputTransformation
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.tv.material3.Button
import androidx.tv.material3.ClickableSurfaceDefaults
import androidx.tv.material3.ExperimentalTvMaterial3Api
import androidx.tv.material3.Icon
import androidx.tv.material3.LocalContentColor
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.OutlinedButton
import androidx.tv.material3.Surface
import androidx.tv.material3.SurfaceDefaults
import androidx.tv.material3.Text
import com.jagapathi.immichtv.R
import com.jagapathi.immichtv.model.AuthMethod
import com.jagapathi.immichtv.network.DiscoveredServer
import com.jagapathi.immichtv.network.PairingSessionInfo
import com.jagapathi.immichtv.network.needsLocalNetworkPermission
import com.jagapathi.immichtv.ui.components.CustomHeadersDialog
import com.jagapathi.immichtv.ui.components.QrCodeBox
import com.jagapathi.immichtv.ui.components.TvTextField
import com.jagapathi.immichtv.ui.components.asString
import com.jagapathi.immichtv.ui.components.tryRequestFocus
import kotlinx.coroutines.delay

private enum class PendingLanAction {
    Login,
    Discovery,
    Pairing
}

@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
fun AuthScreen(
    viewModel: AuthViewModel,
    onLoginSuccess: (profileId: String) -> Unit
) {
    val authMethod by viewModel.authMethod.collectAsStateWithLifecycle()
    val serverUrl by viewModel.serverUrl.collectAsStateWithLifecycle()
    val email by viewModel.email.collectAsStateWithLifecycle()
    val password by viewModel.password.collectAsStateWithLifecycle()
    val apiKey by viewModel.apiKey.collectAsStateWithLifecycle()
    val customHeaders by viewModel.customHeaders.collectAsStateWithLifecycle()
    val errorMessage by viewModel.errorMessage.collectAsStateWithLifecycle()
    val isLoading by viewModel.isLoading.collectAsStateWithLifecycle()
    val loginSuccessProfileId by viewModel.loginSuccessProfileId.collectAsStateWithLifecycle()
    val discoveredServers by viewModel.discoveredServers.collectAsStateWithLifecycle()
    val isDiscovering by viewModel.isDiscovering.collectAsStateWithLifecycle()
    val discoveryCompleted by viewModel.discoveryCompleted.collectAsStateWithLifecycle()
    val pairingState by viewModel.pairingState.collectAsStateWithLifecycle()

    var showDiscoveryDialog by remember { mutableStateOf(false) }
    var showHeadersDialog by remember { mutableStateOf(false) }
    var pendingLanAction by remember { mutableStateOf<PendingLanAction?>(null) }

    val context = LocalContext.current
    val localNetworkPermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) {
        val action = pendingLanAction
        pendingLanAction = null
        when (action) {
            PendingLanAction.Login -> viewModel.login()
            PendingLanAction.Discovery -> {
                showDiscoveryDialog = true
                viewModel.startDiscovery()
            }
            PendingLanAction.Pairing -> viewModel.startPhonePairing()
            null -> Unit
        }
    }

    val lanDiscoveryFocusRequester = remember { FocusRequester() }
    val phonePairingFocusRequester = remember { FocusRequester() }
    val customHeadersFocusRequester = remember { FocusRequester() }
    val serverUrlFocusRequester = remember { FocusRequester() }
    val emailFocusRequester = remember { FocusRequester() }
    val passwordFocusRequester = remember { FocusRequester() }
    val apiKeyFocusRequester = remember { FocusRequester() }

    var hadHeadersDialog by remember { mutableStateOf(false) }
    var hadDiscoveryDialog by remember { mutableStateOf(false) }
    var selectedServerFromDiscovery by remember { mutableStateOf(false) }
    var hadPairingDialog by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) {
        val target = when {
            serverUrl.isBlank() -> serverUrlFocusRequester
            authMethod == AuthMethod.ApiKey -> apiKeyFocusRequester
            email.isBlank() -> emailFocusRequester
            else -> passwordFocusRequester
        }
        target.tryRequestFocus()
    }

    LaunchedEffect(showHeadersDialog) {
        if (showHeadersDialog) {
            hadHeadersDialog = true
        } else if (hadHeadersDialog) {
            hadHeadersDialog = false
            withFrameNanos { }
            if (!customHeadersFocusRequester.tryRequestFocus()) {
                withFrameNanos { }
                customHeadersFocusRequester.tryRequestFocus()
            }
        }
    }

    LaunchedEffect(showDiscoveryDialog) {
        if (showDiscoveryDialog) {
            hadDiscoveryDialog = true
        } else if (hadDiscoveryDialog) {
            hadDiscoveryDialog = false
            val target = if (selectedServerFromDiscovery) {
                selectedServerFromDiscovery = false
                if (authMethod == AuthMethod.ApiKey) apiKeyFocusRequester else emailFocusRequester
            } else {
                lanDiscoveryFocusRequester
            }
            withFrameNanos { }
            if (!target.tryRequestFocus()) {
                withFrameNanos { }
                target.tryRequestFocus()
            }
        }
    }

    val isPairingDialogOpen = pairingState !is PairingUiState.Idle
    LaunchedEffect(isPairingDialogOpen) {
        if (isPairingDialogOpen) {
            hadPairingDialog = true
        } else if (hadPairingDialog) {
            hadPairingDialog = false
            if (!isLoading) {
                withFrameNanos { }
                if (!phonePairingFocusRequester.tryRequestFocus()) {
                    withFrameNanos { }
                    phonePairingFocusRequester.tryRequestFocus()
                }
            }
        }
    }

    LaunchedEffect(loginSuccessProfileId) {
        val profileId = loginSuccessProfileId ?: return@LaunchedEffect
        viewModel.resetLoginSuccessEvent()
        onLoginSuccess(profileId)
    }

    fun hasLocalNetworkPermission(): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.CINNAMON_BUN) return true
        return ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_LOCAL_NETWORK) ==
            PackageManager.PERMISSION_GRANTED
    }

    val submitLogin = {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.CINNAMON_BUN &&
            context.needsLocalNetworkPermission(serverUrl)
        ) {
            pendingLanAction = PendingLanAction.Login
            localNetworkPermissionLauncher.launch(Manifest.permission.ACCESS_LOCAL_NETWORK)
        } else {
            viewModel.login()
        }
    }

    val openLanDiscovery = {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.CINNAMON_BUN && !hasLocalNetworkPermission()) {
            pendingLanAction = PendingLanAction.Discovery
            localNetworkPermissionLauncher.launch(Manifest.permission.ACCESS_LOCAL_NETWORK)
        } else {
            showDiscoveryDialog = true
            viewModel.startDiscovery()
        }
    }

    val openPhonePairing = {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.CINNAMON_BUN && !hasLocalNetworkPermission()) {
            pendingLanAction = PendingLanAction.Pairing
            localNetworkPermissionLauncher.launch(Manifest.permission.ACCESS_LOCAL_NETWORK)
        } else {
            viewModel.startPhonePairing()
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 48.dp, vertical = 20.dp),
        contentAlignment = Alignment.Center
    ) {
        Column(
            modifier = Modifier
                .widthIn(max = 520.dp)
                .fillMaxWidth(),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Image(
                    painter = painterResource(R.drawable.ic_launcher_foreground),
                    contentDescription = null,
                    modifier = Modifier.size(52.dp)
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

            Spacer(modifier = Modifier.height(16.dp))

            // Quick TV onboarding shortcuts: LAN discovery & QR phone sign-in.
            Row(
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                OutlinedButton(
                    onClick = openLanDiscovery,
                    enabled = !isLoading,
                    modifier = Modifier
                        .weight(1f)
                        .focusRequester(lanDiscoveryFocusRequester)
                ) {
                    Icon(
                        painter = painterResource(R.drawable.ic_wifi),
                        contentDescription = null,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = stringResource(R.string.auth_find_on_lan),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                OutlinedButton(
                    onClick = openPhonePairing,
                    enabled = !isLoading,
                    modifier = Modifier
                        .weight(1f)
                        .focusRequester(phonePairingFocusRequester)
                ) {
                    Icon(
                        painter = painterResource(R.drawable.ic_qr_code),
                        contentDescription = null,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = stringResource(R.string.auth_pair_from_phone),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }

            Spacer(modifier = Modifier.height(14.dp))

            // Auth method switcher (Email & Password vs API Key for OIDC/SSO or scoped keys).
            Row(
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                AuthModeOption(
                    label = stringResource(R.string.auth_mode_password),
                    selected = authMethod == AuthMethod.SessionToken,
                    enabled = !isLoading,
                    onClick = { viewModel.onAuthMethodChange(AuthMethod.SessionToken) },
                    modifier = Modifier.weight(1f)
                )
                AuthModeOption(
                    label = stringResource(R.string.auth_mode_api_key),
                    selected = authMethod == AuthMethod.ApiKey,
                    enabled = !isLoading,
                    onClick = { viewModel.onAuthMethodChange(AuthMethod.ApiKey) },
                    modifier = Modifier.weight(1f)
                )
            }

            Spacer(modifier = Modifier.height(14.dp))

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

            when (authMethod) {
                AuthMethod.SessionToken -> {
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
                }
                AuthMethod.ApiKey -> {
                    TvTextField(
                        value = apiKey,
                        onValueChange = viewModel::onApiKeyChange,
                        label = stringResource(R.string.auth_api_key),
                        placeholder = stringResource(R.string.auth_api_key_placeholder),
                        enabled = !isLoading,
                        outputTransformation = PasswordOutputTransformation,
                        keyboardOptions = KeyboardOptions(
                            autoCorrectEnabled = false,
                            keyboardType = KeyboardType.Password,
                            imeAction = ImeAction.Done
                        ),
                        hideKeyboardOnDone = true,
                        modifier = Modifier.focusRequester(apiKeyFocusRequester)
                    )
                    Spacer(modifier = Modifier.height(6.dp))
                    Text(
                        text = stringResource(R.string.auth_api_key_hint),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = TextAlign.Start,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            }

            Spacer(modifier = Modifier.height(12.dp))

            OutlinedButton(
                onClick = { showHeadersDialog = true },
                enabled = !isLoading,
                modifier = Modifier
                    .fillMaxWidth()
                    .focusRequester(customHeadersFocusRequester)
            ) {
                Icon(
                    painter = painterResource(R.drawable.ic_tune),
                    contentDescription = null,
                    modifier = Modifier.size(18.dp)
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = if (customHeaders.isEmpty()) {
                        stringResource(R.string.auth_custom_headers)
                    } else {
                        stringResource(R.string.auth_custom_headers_count, customHeaders.size)
                    }
                )
            }

            Spacer(modifier = Modifier.height(16.dp))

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
                Spacer(modifier = Modifier.height(14.dp))
                Text(
                    text = message.asString(),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.error,
                    textAlign = TextAlign.Center
                )
            }
        }
    }

    if (showHeadersDialog) {
        CustomHeadersDialog(
            headers = customHeaders,
            onAddHeader = viewModel::addCustomHeader,
            onRemoveHeader = viewModel::removeCustomHeader,
            onDismiss = { showHeadersDialog = false }
        )
    }

    if (showDiscoveryDialog) {
        LanDiscoveryDialog(
            servers = discoveredServers,
            isDiscovering = isDiscovering,
            discoveryCompleted = discoveryCompleted,
            onSelect = { server ->
                selectedServerFromDiscovery = true
                showDiscoveryDialog = false
                viewModel.selectDiscoveredServer(server)
            },
            onRescan = viewModel::startDiscovery,
            onDismiss = {
                showDiscoveryDialog = false
                viewModel.stopDiscovery()
            }
        )
    }

    if (isPairingDialogOpen) {
        PhonePairingDialog(
            state = pairingState,
            remainingMillisProvider = viewModel::remainingPairingMillis,
            onExpired = viewModel::onPairingExpired,
            onRetry = viewModel::startPhonePairing,
            onDismiss = viewModel::stopPhonePairing
        )
    }
}

@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
private fun AuthModeOption(
    label: String,
    selected: Boolean,
    enabled: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        onClick = onClick,
        enabled = enabled,
        scale = ClickableSurfaceDefaults.scale(focusedScale = 1.03f),
        colors = ClickableSurfaceDefaults.colors(
            containerColor = if (selected) {
                MaterialTheme.colorScheme.primaryContainer
            } else {
                MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f)
            },
            focusedContainerColor = MaterialTheme.colorScheme.onSurface,
            contentColor = if (selected) {
                MaterialTheme.colorScheme.onPrimaryContainer
            } else {
                MaterialTheme.colorScheme.onSurface
            },
            focusedContentColor = MaterialTheme.colorScheme.inverseOnSurface
        ),
        shape = ClickableSurfaceDefaults.shape(MaterialTheme.shapes.small),
        modifier = modifier
    ) {
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 10.dp)
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelLarge,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
private fun LanDiscoveryDialog(
    servers: List<DiscoveredServer>,
    isDiscovering: Boolean,
    discoveryCompleted: Boolean,
    onSelect: (DiscoveredServer) -> Unit,
    onRescan: () -> Unit,
    onDismiss: () -> Unit
) {
    val firstItemFocus = remember { FocusRequester() }
    val closeFocus = remember { FocusRequester() }

    LaunchedEffect(servers.isNotEmpty(), isDiscovering) {
        val target = if (servers.isNotEmpty()) firstItemFocus else closeFocus
        if (!target.tryRequestFocus()) {
            withFrameNanos { }
            target.tryRequestFocus()
        }
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            shape = RoundedCornerShape(16.dp),
            colors = SurfaceDefaults.colors(containerColor = MaterialTheme.colorScheme.surface),
            modifier = Modifier
                .widthIn(min = 480.dp, max = 620.dp)
                .padding(24.dp)
        ) {
            Column(modifier = Modifier.padding(28.dp)) {
                Text(
                    text = stringResource(R.string.discovery_title),
                    style = MaterialTheme.typography.headlineSmall
                )
                Spacer(modifier = Modifier.height(12.dp))

                if (isDiscovering) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp)
                        Text(
                            text = stringResource(R.string.discovery_scanning),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Spacer(modifier = Modifier.height(12.dp))
                }

                if (servers.isNotEmpty()) {
                    LazyColumn(
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = 220.dp)
                    ) {
                        items(servers, key = { it.url }) { server ->
                            val isFirst = servers.firstOrNull() == server
                            Surface(
                                onClick = { onSelect(server) },
                                scale = ClickableSurfaceDefaults.scale(focusedScale = 1.03f),
                                colors = ClickableSurfaceDefaults.colors(
                                    containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f),
                                    focusedContainerColor = MaterialTheme.colorScheme.onSurface,
                                    contentColor = MaterialTheme.colorScheme.onSurface,
                                    focusedContentColor = MaterialTheme.colorScheme.inverseOnSurface
                                ),
                                shape = ClickableSurfaceDefaults.shape(MaterialTheme.shapes.small),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .then(if (isFirst) Modifier.focusRequester(firstItemFocus) else Modifier)
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 16.dp, vertical = 14.dp)
                                ) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = server.name,
                                            style = MaterialTheme.typography.titleMedium,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        Text(
                                            text = server.url,
                                            style = MaterialTheme.typography.bodySmall,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                    server.version?.let { ver ->
                                        Spacer(modifier = Modifier.width(12.dp))
                                        Text(
                                            text = ver,
                                            style = MaterialTheme.typography.labelMedium
                                        )
                                    }
                                }
                            }
                        }
                    }
                } else if (!isDiscovering && discoveryCompleted) {
                    Text(
                        text = stringResource(R.string.discovery_empty),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }

                Spacer(modifier = Modifier.height(20.dp))
                Row(
                    horizontalArrangement = Arrangement.End,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    if (!isDiscovering) {
                        OutlinedButton(onClick = onRescan) {
                            Text(stringResource(R.string.discovery_rescan))
                        }
                        Spacer(modifier = Modifier.width(12.dp))
                    }
                    Button(
                        onClick = onDismiss,
                        modifier = Modifier.focusRequester(closeFocus)
                    ) {
                        Text(stringResource(R.string.close))
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
private fun PhonePairingDialog(
    state: PairingUiState,
    remainingMillisProvider: (PairingSessionInfo) -> Long,
    onExpired: () -> Unit,
    onRetry: () -> Unit,
    onDismiss: () -> Unit
) {
    val closeFocus = remember { FocusRequester() }
    LaunchedEffect(state) {
        if (!closeFocus.tryRequestFocus()) {
            withFrameNanos { }
            closeFocus.tryRequestFocus()
        }
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            shape = RoundedCornerShape(16.dp),
            colors = SurfaceDefaults.colors(containerColor = MaterialTheme.colorScheme.surface),
            modifier = Modifier
                .widthIn(min = 520.dp, max = 720.dp)
                .padding(24.dp)
        ) {
            Column(modifier = Modifier.padding(28.dp)) {
                Text(
                    text = stringResource(R.string.pairing_title),
                    style = MaterialTheme.typography.headlineSmall
                )
                Spacer(modifier = Modifier.height(12.dp))

                when (state) {
                    is PairingUiState.Active -> {
                        val info = state.info
                        var remainingMillis by remember(info.expiresAtElapsedMillis) {
                            mutableLongStateOf(remainingMillisProvider(info))
                        }
                        LaunchedEffect(info.expiresAtElapsedMillis) {
                            while (true) {
                                val rem = remainingMillisProvider(info)
                                remainingMillis = rem
                                if (rem <= 0L) {
                                    onExpired()
                                    break
                                }
                                delay(minOf(1_000L, rem))
                            }
                        }
                        val remainingSeconds = (remainingMillis + 999L) / 1_000L
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(24.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            QrCodeBox(
                                content = info.qrUrl,
                                contentDescription = stringResource(R.string.pairing_qr_content_description),
                                modifier = Modifier.size(200.dp)
                            )
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = stringResource(R.string.pairing_subtitle),
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                Spacer(modifier = Modifier.height(12.dp))
                                Text(
                                    text = stringResource(R.string.pairing_manual_hint, info.manualUrl, info.shortCode),
                                    style = MaterialTheme.typography.titleSmall
                                )
                                Spacer(modifier = Modifier.height(8.dp))
                                val mins = remainingSeconds / 60
                                val secs = remainingSeconds % 60
                                Text(
                                    text = stringResource(R.string.pairing_expires_in, "%d:%02d".format(mins, secs)),
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.primary
                                )
                                Spacer(modifier = Modifier.height(12.dp))
                                Text(
                                    text = stringResource(R.string.pairing_security_notice),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier
                                        .background(
                                            MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f),
                                            RoundedCornerShape(8.dp)
                                        )
                                        .padding(10.dp)
                                )
                            }
                        }
                    }
                    PairingUiState.Starting -> {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp)
                            Text(
                                text = stringResource(R.string.pairing_starting),
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                    is PairingUiState.Error -> {
                        Text(
                            text = state.message.asString(),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.error
                        )
                    }
                    PairingUiState.Idle -> Unit
                }

                Spacer(modifier = Modifier.height(20.dp))
                Row(
                    horizontalArrangement = Arrangement.End,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    if (state is PairingUiState.Error) {
                        OutlinedButton(onClick = onRetry) {
                            Text(stringResource(R.string.retry))
                        }
                        Spacer(modifier = Modifier.width(12.dp))
                    }
                    Button(
                        onClick = onDismiss,
                        modifier = Modifier.focusRequester(closeFocus)
                    ) {
                        Text(stringResource(R.string.cancel))
                    }
                }
            }
        }
    }
}

private val PasswordOutputTransformation = OutputTransformation {
    if (length > 0) replace(0, length, "\u2022".repeat(length))
}
