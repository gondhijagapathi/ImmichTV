package com.jagapathi.immichtv.ui.profiles

import androidx.activity.compose.BackHandler
import androidx.annotation.DrawableRes
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.basicMarquee
import androidx.compose.foundation.border
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.zIndex
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.tv.material3.Border
import androidx.tv.material3.Button
import androidx.tv.material3.ClickableSurfaceDefaults
import androidx.tv.material3.ExperimentalTvMaterial3Api
import androidx.tv.material3.Icon
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.OutlinedButton
import androidx.tv.material3.Surface
import androidx.tv.material3.SurfaceDefaults
import androidx.tv.material3.Text
import com.jagapathi.immichtv.R
import com.jagapathi.immichtv.model.UserProfile
import com.jagapathi.immichtv.ui.components.ConfirmDialog
import com.jagapathi.immichtv.ui.components.PinEntryDialog
import com.jagapathi.immichtv.ui.components.ProfileAvatar
import com.jagapathi.immichtv.ui.components.rememberAvatarFile
import com.jagapathi.immichtv.ui.components.SetPinDialog
import com.jagapathi.immichtv.ui.components.lockoutSeconds
import com.jagapathi.immichtv.ui.components.toMessage
import com.jagapathi.immichtv.ui.components.requestFocusWithRetry
import com.jagapathi.immichtv.ui.components.tryRequestFocus
import kotlinx.coroutines.delay
import java.io.File

@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
fun ProfilesScreen(
    viewModel: ProfilesViewModel,
    onOpenProfile: (profileId: String) -> Unit,
    onAddProfile: (prefillServerUrl: String?) -> Unit,
    onForgotPin: (profile: UserProfile) -> Unit,
    onActiveProfileRemoved: () -> Unit,
    onAllProfilesRemoved: () -> Unit
) {
    val profiles by viewModel.profiles.collectAsStateWithLifecycle()
    val activeProfile by viewModel.activeProfile.collectAsStateWithLifecycle()
    val avatarVersions by viewModel.avatarVersions.collectAsStateWithLifecycle()
    val isManaging by viewModel.isManaging.collectAsStateWithLifecycle()
    val dialog by viewModel.dialog.collectAsStateWithLifecycle()
    val isBusy by viewModel.isBusy.collectAsStateWithLifecycle()
    val event by viewModel.event.collectAsStateWithLifecycle()

    LaunchedEffect(event) {
        val current = event ?: return@LaunchedEffect
        viewModel.consumeEvent()
        when (current) {
            is ProfilesEvent.OpenProfile -> onOpenProfile(current.profileId)
            is ProfilesEvent.ForgotPin -> onForgotPin(current.profile)
            ProfilesEvent.ActiveProfileRemoved -> onActiveProfileRemoved()
            ProfilesEvent.AllProfilesRemoved -> onAllProfilesRemoved()
        }
    }

    BackHandler(enabled = isManaging && dialog == null) {
        viewModel.toggleManageMode(false)
    }

    val duplicateNames = remember(profiles) {
        profiles.groupingBy { it.name.trim().lowercase() }.eachCount().filterValues { it > 1 }.keys
    }
    val hasMultipleServers = remember(profiles) {
        profiles.mapNotNull { it.serverHost()?.lowercase() }.toSet().size > 1
    }

    val profileIds = remember(profiles) { profiles.map { it.id } }
    val initialFocusId = remember(profiles, activeProfile, isManaging) {
        if (!isManaging && activeProfile != null && profiles.any { it.id == activeProfile?.id }) {
            activeProfile?.id
        } else {
            profiles.firstOrNull()?.id
        }
    }
    val primaryFocusRequester = remember { FocusRequester() }
    var lastInitialFocusId by remember { mutableStateOf<String?>(null) }
    var lastIsManaging by remember { mutableStateOf(isManaging) }
    var lastProfileIds by remember { mutableStateOf(profileIds) }
    var hadDialog by remember { mutableStateOf(false) }

    LaunchedEffect(initialFocusId, isManaging, profileIds, dialog) {
        if (dialog != null) {
            hadDialog = true
            return@LaunchedEffect
        }
        val focusTargetChanged = initialFocusId != lastInitialFocusId || isManaging != lastIsManaging
        val profileRemoved = profileIds.size < lastProfileIds.size || (hadDialog && profileIds != lastProfileIds)
        lastInitialFocusId = initialFocusId
        lastIsManaging = isManaging
        lastProfileIds = profileIds
        hadDialog = false
        if (initialFocusId != null && (focusTargetChanged || profileRemoved)) {
            primaryFocusRequester.requestFocusWithRetry()
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 48.dp, vertical = 32.dp),
        contentAlignment = Alignment.Center
    ) {
        Column(
            modifier = Modifier.fillMaxWidth(),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Image(
                    painter = painterResource(R.drawable.ic_launcher_foreground),
                    contentDescription = null,
                    modifier = Modifier.size(44.dp)
                )
                Text(
                    text = stringResource(R.string.app_name),
                    style = MaterialTheme.typography.titleLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            Spacer(modifier = Modifier.height(12.dp))

            Text(
                text = stringResource(if (isManaging) R.string.manage_profiles else R.string.choose_profile),
                style = MaterialTheme.typography.headlineLarge,
                textAlign = TextAlign.Center
            )
            if (isManaging) {
                Spacer(modifier = Modifier.height(6.dp))
                Text(
                    text = stringResource(R.string.manage_profiles_subtitle),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center
                )
            }

            Spacer(modifier = Modifier.height(32.dp))

            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(28.dp, Alignment.CenterHorizontally),
                verticalArrangement = Arrangement.spacedBy(24.dp),
                maxItemsInEachRow = 5
            ) {
                profiles.forEach { profile ->
                    key(profile.id) {
                        val subtitle = profileSubtitle(
                            profile = profile,
                            showEmail = profile.name.trim().lowercase() in duplicateNames,
                            showHost = hasMultipleServers
                        )
                        val version = avatarVersions[profile.id] ?: 0L
                        val avatar = rememberAvatarFile(profile.id, version, viewModel::avatarFile)
                        ProfileTile(
                            profile = profile,
                            subtitle = subtitle,
                            avatarFile = avatar.file,
                            avatarVersion = version,
                            isManaging = isManaging,
                            enabled = !isBusy,
                            onClick = { viewModel.onProfileClick(profile) },
                            modifier = if (profile.id == initialFocusId) {
                                Modifier.focusRequester(primaryFocusRequester)
                            } else {
                                Modifier
                            }
                        )
                    }
                }

                if (!isManaging) {
                    AddProfileTile(
                        enabled = !isBusy,
                        onClick = { onAddProfile(viewModel.preferredServerUrl()) }
                    )
                }
            }

            if (profiles.isNotEmpty()) {
                Spacer(modifier = Modifier.height(32.dp))
                // Hold a fixed height so switching between the button and spinner doesn't shift the
                // vertically centered column, and delay the spinner briefly to avoid 1-frame flashes.
                var showBusySpinner by remember { mutableStateOf(false) }
                LaunchedEffect(isBusy, dialog) {
                    if (isBusy && dialog == null) {
                        delay(BusySpinnerDelayMillis)
                        showBusySpinner = true
                    } else {
                        showBusySpinner = false
                    }
                }
                Box(
                    modifier = Modifier.height(FooterActionHeight),
                    contentAlignment = Alignment.Center
                ) {
                    if (showBusySpinner) {
                        CircularProgressIndicator(modifier = Modifier.size(28.dp), strokeWidth = 2.5.dp)
                    } else if (isManaging) {
                        Button(onClick = { viewModel.toggleManageMode(false) }) {
                            Text(stringResource(R.string.done))
                        }
                    } else {
                        OutlinedButton(onClick = { viewModel.toggleManageMode(true) }) {
                            Text(stringResource(R.string.manage_profiles))
                        }
                    }
                }
            }
        }
    }

    when (val activeDialog = dialog) {
        is ProfilesDialog.ManageActions -> {
            val latest = profiles.find { it.id == activeDialog.profile.id } ?: activeDialog.profile
            val version = avatarVersions[latest.id] ?: 0L
            val avatar = rememberAvatarFile(latest.id, version, viewModel::avatarFile)
            ManageProfileDialog(
                profile = latest,
                avatarFile = avatar.file,
                avatarVersion = version,
                onSetPin = { viewModel.onSetPinClick(latest) },
                onChangePin = { viewModel.onChangePinClick(latest) },
                onRemovePin = { viewModel.onRemovePinClick(latest) },
                onRemoveProfile = { viewModel.onRemoveProfileClick(latest) },
                onDismiss = viewModel::dismissDialog
            )
        }
        is ProfilesDialog.VerifyPin -> {
            val titleRes = when (activeDialog.purpose) {
                PinPurpose.Unlock -> R.string.pin_enter_title
                PinPurpose.ChangePin,
                PinPurpose.RemovePin,
                PinPurpose.RemoveProfile -> R.string.pin_enter_current_title
            }
            PinEntryDialog(
                title = stringResource(titleRes),
                subtitle = activeDialog.profile.name,
                errorMessage = activeDialog.error.toMessage(),
                errorVersion = activeDialog.error?.version ?: 0,
                isBusy = isBusy,
                lockoutSeconds = activeDialog.error.lockoutSeconds(),
                onLockoutExpired = viewModel::onLockoutExpired,
                onForgotPin = { viewModel.onForgotPin(activeDialog.profile) },
                onDismiss = viewModel::dismissDialog,
                onPinComplete = viewModel::onPinSubmitted
            )
        }
        is ProfilesDialog.SetPin -> {
            SetPinDialog(
                profileName = activeDialog.profile.name,
                isBusy = isBusy,
                onDismiss = viewModel::dismissDialog,
                onPinConfirmed = viewModel::onNewPinConfirmed
            )
        }
        is ProfilesDialog.ConfirmRemove -> {
            ConfirmDialog(
                title = stringResource(R.string.remove_profile),
                message = stringResource(R.string.remove_profile_confirm, activeDialog.profile.name),
                confirmLabel = stringResource(R.string.remove_profile),
                isBusy = isBusy,
                onDismiss = viewModel::dismissDialog,
                onConfirm = viewModel::onConfirmRemoveProfile
            )
        }
        null -> Unit
    }
}

@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
private fun ProfileTile(
    profile: UserProfile,
    subtitle: String?,
    avatarFile: File?,
    avatarVersion: Long,
    isManaging: Boolean,
    enabled: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val interactionSource = remember { MutableInteractionSource() }
    val isFocused by interactionSource.collectIsFocusedAsState()

    val onSurface = MaterialTheme.colorScheme.onSurface
    val surfaceVariant = MaterialTheme.colorScheme.surfaceVariant
    val focusedBorder = remember(onSurface) { Border(BorderStroke(3.dp, onSurface), shape = CircleShape) }

    Column(
        modifier = Modifier
            .width(136.dp)
            .zIndex(if (isFocused) 1f else 0f),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Box(contentAlignment = Alignment.BottomEnd) {
            Surface(
                // Guard in onClick instead of toggling enabled=false while busy so tv-material
                // doesn't dim the tile, drop scale, or flash its square focusedDisabledBorder.
                onClick = { if (enabled) onClick() },
                interactionSource = interactionSource,
                shape = ClickableSurfaceDefaults.shape(CircleShape),
                scale = ClickableSurfaceDefaults.scale(
                    focusedScale = 1.08f,
                    pressedScale = 1.08f,
                    focusedDisabledScale = 1.08f
                ),
                border = ClickableSurfaceDefaults.border(
                    focusedBorder = focusedBorder,
                    pressedBorder = focusedBorder,
                    focusedDisabledBorder = focusedBorder
                ),
                colors = ClickableSurfaceDefaults.colors(
                    containerColor = surfaceVariant,
                    focusedContainerColor = surfaceVariant,
                    pressedContainerColor = surfaceVariant,
                    disabledContainerColor = surfaceVariant
                ),
                modifier = modifier.size(116.dp)
            ) {
                ProfileAvatar(
                    profileId = profile.id,
                    name = profile.name,
                    avatarFile = avatarFile,
                    avatarVersion = avatarVersion,
                    initialsStyle = MaterialTheme.typography.headlineMedium,
                    modifier = Modifier.fillMaxSize()
                )
            }

            val badgeIcon = when {
                isManaging -> R.drawable.ic_edit
                profile.hasPin -> R.drawable.ic_lock
                else -> null
            }
            if (badgeIcon != null) {
                Box(
                    modifier = Modifier
                        .size(30.dp)
                        .clip(CircleShape)
                        .background(MaterialTheme.colorScheme.surface)
                        .border(BorderStroke(1.5.dp, MaterialTheme.colorScheme.borderVariant), CircleShape),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        painter = painterResource(badgeIcon),
                        contentDescription = if (!isManaging && profile.hasPin) {
                            stringResource(R.string.profile_locked)
                        } else {
                            null
                        },
                        tint = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.size(16.dp)
                    )
                }
            }
        }

        Spacer(modifier = Modifier.height(12.dp))
        Text(
            text = profile.name,
            style = MaterialTheme.typography.titleMedium,
            maxLines = 1,
            overflow = if (isFocused) TextOverflow.Clip else TextOverflow.Ellipsis,
            textAlign = TextAlign.Center,
            modifier = if (isFocused) Modifier.basicMarquee() else Modifier
        )
        if (subtitle != null) {
            Spacer(modifier = Modifier.height(2.dp))
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                textAlign = TextAlign.Center
            )
        }
    }
}

@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
private fun AddProfileTile(
    enabled: Boolean,
    onClick: () -> Unit
) {
    val interactionSource = remember { MutableInteractionSource() }
    val isFocused by interactionSource.collectIsFocusedAsState()

    val onSurface = MaterialTheme.colorScheme.onSurface
    val focusedBorder = remember(onSurface) { Border(BorderStroke(3.dp, onSurface), shape = CircleShape) }

    Column(
        modifier = Modifier
            .width(136.dp)
            .zIndex(if (isFocused) 1f else 0f),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Surface(
            onClick = { if (enabled) onClick() },
            interactionSource = interactionSource,
            shape = ClickableSurfaceDefaults.shape(CircleShape),
            scale = ClickableSurfaceDefaults.scale(
                focusedScale = 1.08f,
                pressedScale = 1.08f,
                focusedDisabledScale = 1.08f
            ),
            border = ClickableSurfaceDefaults.border(
                focusedBorder = focusedBorder,
                pressedBorder = focusedBorder,
                focusedDisabledBorder = focusedBorder
            ),
            colors = ClickableSurfaceDefaults.colors(
                containerColor = MaterialTheme.colorScheme.surfaceVariant,
                contentColor = MaterialTheme.colorScheme.onSurfaceVariant,
                focusedContainerColor = onSurface,
                focusedContentColor = MaterialTheme.colorScheme.inverseOnSurface,
                pressedContainerColor = onSurface,
                pressedContentColor = MaterialTheme.colorScheme.inverseOnSurface
            ),
            modifier = Modifier.size(116.dp)
        ) {
            Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Icon(
                    painter = painterResource(R.drawable.ic_add),
                    contentDescription = null,
                    modifier = Modifier.size(40.dp)
                )
            }
        }
        Spacer(modifier = Modifier.height(12.dp))
        Text(
            text = stringResource(R.string.add_profile),
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            textAlign = TextAlign.Center
        )
    }
}

@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
private fun ManageProfileDialog(
    profile: UserProfile,
    avatarFile: File?,
    avatarVersion: Long,
    onSetPin: () -> Unit,
    onChangePin: () -> Unit,
    onRemovePin: () -> Unit,
    onRemoveProfile: () -> Unit,
    onDismiss: () -> Unit
) {
    val firstActionFocus = remember { FocusRequester() }

    Dialog(onDismissRequest = onDismiss) {
        LaunchedEffect(Unit) {
            firstActionFocus.tryRequestFocus()
        }

        Surface(
            modifier = Modifier
                .width(420.dp)
                .wrapContentHeight(),
            shape = MaterialTheme.shapes.extraLarge,
            colors = SurfaceDefaults.colors(
                containerColor = MaterialTheme.colorScheme.surface,
                contentColor = MaterialTheme.colorScheme.onSurface
            )
        ) {
            Column(modifier = Modifier.padding(24.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    ProfileAvatar(
                        profileId = profile.id,
                        name = profile.name,
                        avatarFile = avatarFile,
                        avatarVersion = avatarVersion,
                        initialsStyle = MaterialTheme.typography.titleMedium,
                        modifier = Modifier.size(48.dp)
                    )
                    Spacer(modifier = Modifier.width(16.dp))
                    Column {
                        Text(
                            text = profile.name,
                            style = MaterialTheme.typography.titleLarge,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        val detail = listOfNotNull(
                            profile.email?.takeIf { !it.equals(profile.name, ignoreCase = true) },
                            profile.serverHost()
                        ).joinToString(" · ")
                        if (detail.isNotEmpty()) {
                            Text(
                                text = detail,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }

                Spacer(modifier = Modifier.height(20.dp))

                if (profile.hasPin) {
                    ManageActionRow(
                        label = stringResource(R.string.pin_change),
                        iconRes = R.drawable.ic_lock,
                        onClick = onChangePin,
                        modifier = Modifier.focusRequester(firstActionFocus)
                    )
                    ManageActionRow(
                        label = stringResource(R.string.pin_remove),
                        iconRes = R.drawable.ic_lock,
                        onClick = onRemovePin
                    )
                } else {
                    ManageActionRow(
                        label = stringResource(R.string.pin_set),
                        iconRes = R.drawable.ic_lock,
                        onClick = onSetPin,
                        modifier = Modifier.focusRequester(firstActionFocus)
                    )
                }

                ManageActionRow(
                    label = stringResource(R.string.remove_profile),
                    iconRes = R.drawable.ic_delete,
                    onClick = onRemoveProfile
                )

                Spacer(modifier = Modifier.height(12.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End
                ) {
                    OutlinedButton(onClick = onDismiss) {
                        Text(stringResource(R.string.close))
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
private fun ManageActionRow(
    label: String,
    @DrawableRes iconRes: Int,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        onClick = onClick,
        shape = ClickableSurfaceDefaults.shape(MaterialTheme.shapes.small),
        scale = ClickableSurfaceDefaults.scale(focusedScale = 1.03f),
        colors = ClickableSurfaceDefaults.colors(
            containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f),
            contentColor = MaterialTheme.colorScheme.onSurface,
            focusedContainerColor = MaterialTheme.colorScheme.onSurface,
            focusedContentColor = MaterialTheme.colorScheme.inverseOnSurface
        ),
        modifier = modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp)
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                painter = painterResource(iconRes),
                contentDescription = null,
                modifier = Modifier.size(20.dp)
            )
            Spacer(modifier = Modifier.width(12.dp))
            Text(text = label, style = MaterialTheme.typography.bodyLarge)
        }
    }
}

private fun profileSubtitle(
    profile: UserProfile,
    showEmail: Boolean,
    showHost: Boolean
): String? {
    val parts = buildList {
        if (showEmail) {
            profile.email?.takeIf { !it.equals(profile.name, ignoreCase = true) }?.let(::add)
        }
        if (showHost) {
            profile.serverHost()?.let(::add)
        }
    }
    return parts.takeIf { it.isNotEmpty() }?.joinToString(" · ")
}

private val FooterActionHeight = 48.dp
private const val BusySpinnerDelayMillis = 150L
