package com.jagapathi.immichtv.ui.settings

import androidx.activity.compose.BackHandler
import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.tv.material3.ClickableSurfaceDefaults
import androidx.tv.material3.ExperimentalTvMaterial3Api
import androidx.tv.material3.Icon
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Surface
import androidx.tv.material3.Text
import com.jagapathi.immichtv.R
import com.jagapathi.immichtv.data.AppTheme
import com.jagapathi.immichtv.model.UserProfile
import com.jagapathi.immichtv.ui.components.PinEntryDialog
import com.jagapathi.immichtv.ui.components.ProfileAvatar
import com.jagapathi.immichtv.ui.components.rememberAvatarFile
import com.jagapathi.immichtv.ui.components.SetPinDialog
import com.jagapathi.immichtv.ui.components.lockoutSeconds
import com.jagapathi.immichtv.ui.components.toMessage
import com.jagapathi.immichtv.ui.components.tryRequestFocus
import java.io.File

enum class SettingsCategory(
    @param:StringRes val titleRes: Int,
    @param:DrawableRes val iconRes: Int
) {
    Appearance(R.string.settings_appearance, R.drawable.ic_brush),
    Profile(R.string.settings_profile, R.drawable.ic_account_circle)
}

@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
fun SettingsScreen(
    viewModel: SettingsViewModel,
    onForgotPin: (UserProfile) -> Unit,
    onBackClick: () -> Unit
) {
    var selectedCategory by rememberSaveable { mutableStateOf(SettingsCategory.Appearance) }
    val currentTheme by viewModel.currentTheme.collectAsStateWithLifecycle()
    val activeProfile by viewModel.activeProfile.collectAsStateWithLifecycle()
    val avatarVersions by viewModel.avatarVersions.collectAsStateWithLifecycle()
    val pinDialog by viewModel.pinDialog.collectAsStateWithLifecycle()
    val isBusy by viewModel.isBusy.collectAsStateWithLifecycle()
    val pinStatusRes by viewModel.pinStatusRes.collectAsStateWithLifecycle()
    val categoryFocusRequesters = remember { SettingsCategory.entries.associateWith { FocusRequester() } }
    val primaryPinActionFocus = remember { FocusRequester() }
    var previousHasPin by remember { mutableStateOf(activeProfile?.hasPin) }
    var pendingPinRefocus by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) { categoryFocusRequesters.getValue(selectedCategory).tryRequestFocus() }
    BackHandler(onBack = onBackClick)

    // When setting or removing a PIN replaces the focused button, move focus to the new primary
    // action once the dialog closes (even if hasPin and pinDialog update on separate frames).
    LaunchedEffect(selectedCategory, activeProfile?.hasPin, pinDialog) {
        val currentHasPin = activeProfile?.hasPin
        if (previousHasPin != null && currentHasPin != null && previousHasPin != currentHasPin) {
            pendingPinRefocus = true
        }
        previousHasPin = currentHasPin
        if (selectedCategory != SettingsCategory.Profile) {
            pendingPinRefocus = false
        } else if (pendingPinRefocus && pinDialog == null) {
            pendingPinRefocus = false
            primaryPinActionFocus.tryRequestFocus()
        }
    }

    Row(
        modifier = Modifier
            .fillMaxSize()
            .padding(48.dp)
    ) {
        // Left Side: Categories
        Column(
            modifier = Modifier
                .weight(0.4f)
                .fillMaxHeight()
        ) {
            Text(
                text = stringResource(R.string.settings),
                style = MaterialTheme.typography.headlineMedium,
                modifier = Modifier.padding(bottom = 32.dp)
            )

            SettingsCategory.entries.forEach { category ->
                CategoryItem(
                    category = category,
                    isSelected = selectedCategory == category,
                    onSelected = {
                        selectedCategory = category
                        viewModel.clearPinStatus()
                    },
                    modifier = Modifier.focusRequester(categoryFocusRequesters.getValue(category))
                )
            }
        }

        Spacer(modifier = Modifier.width(48.dp))

        // Right Side: Content
        Column(
            modifier = Modifier
                .weight(0.6f)
                .fillMaxHeight()
        ) {
            when (selectedCategory) {
                SettingsCategory.Appearance -> {
                    AppearanceSettings(
                        currentTheme = currentTheme,
                        onThemeSelected = { viewModel.setTheme(it) }
                    )
                }
                SettingsCategory.Profile -> {
                    val profile = activeProfile
                    if (profile != null) {
                        val version = avatarVersions[profile.id] ?: 0L
                        val avatar = rememberAvatarFile(profile.id, version, viewModel::avatarFile)
                        ProfileSettings(
                            profile = profile,
                            avatarFile = avatar.file,
                            avatarVersion = version,
                            fallbackUrl = if (avatar.isResolved) profile.profilePictureUrl else null,
                            statusRes = pinStatusRes,
                            primaryPinActionFocus = primaryPinActionFocus,
                            onSetPin = viewModel::onSetPinClick,
                            onChangePin = viewModel::onChangePinClick,
                            onRemovePin = viewModel::onRemovePinClick
                        )
                    }
                }
            }
        }
    }

    when (val dialog = pinDialog) {
        is SettingsPinDialog.VerifyCurrent -> PinEntryDialog(
            title = stringResource(R.string.pin_enter_current_title),
            subtitle = dialog.profile.name,
            errorMessage = dialog.error.toMessage(),
            errorVersion = dialog.error?.version ?: 0,
            isBusy = isBusy,
            lockoutSeconds = dialog.error.lockoutSeconds(),
            onLockoutExpired = viewModel::onLockoutExpired,
            onForgotPin = {
                if (!isBusy) {
                    viewModel.dismissPinDialog()
                    onForgotPin(dialog.profile)
                }
            },
            onDismiss = viewModel::dismissPinDialog,
            onPinComplete = viewModel::onCurrentPinSubmitted
        )
        is SettingsPinDialog.SetNew -> SetPinDialog(
            profileName = dialog.profile.name,
            isBusy = isBusy,
            onDismiss = viewModel::dismissPinDialog,
            onPinConfirmed = viewModel::onNewPinConfirmed
        )
        null -> Unit
    }
}

@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
private fun CategoryItem(
    category: SettingsCategory,
    isSelected: Boolean,
    onSelected: () -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        onClick = onSelected,
        scale = ClickableSurfaceDefaults.scale(focusedScale = 1.05f),
        colors = ClickableSurfaceDefaults.colors(
            containerColor = if (isSelected) MaterialTheme.colorScheme.surfaceVariant else MaterialTheme.colorScheme.surface,
            focusedContainerColor = MaterialTheme.colorScheme.onSurface,
            contentColor = if (isSelected) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface,
            focusedContentColor = MaterialTheme.colorScheme.inverseOnSurface
        ),
        shape = ClickableSurfaceDefaults.shape(MaterialTheme.shapes.medium),
        modifier = modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp)
    ) {
        Row(
            modifier = Modifier
                .padding(16.dp)
                .fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    painter = painterResource(category.iconRes),
                    contentDescription = null,
                    modifier = Modifier.size(24.dp)
                )
                Spacer(modifier = Modifier.width(16.dp))
                Text(
                    text = stringResource(category.titleRes),
                    style = MaterialTheme.typography.titleMedium
                )
            }
            Icon(
                painter = painterResource(R.drawable.ic_chevron_right),
                contentDescription = null,
                modifier = Modifier.size(20.dp)
            )
        }
    }
}

@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
private fun AppearanceSettings(
    currentTheme: AppTheme,
    onThemeSelected: (AppTheme) -> Unit
) {
    Column {
        Text(
            text = stringResource(R.string.settings_appearance),
            style = MaterialTheme.typography.headlineSmall,
            modifier = Modifier.padding(bottom = 24.dp)
        )

        Text(
            text = stringResource(R.string.theme),
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(bottom = 8.dp)
        )

        AppTheme.entries.forEach { theme ->
            ThemeOption(
                theme = theme,
                isSelected = currentTheme == theme,
                onClick = { onThemeSelected(theme) }
            )
        }
    }
}

@Composable
private fun ProfileSettings(
    profile: UserProfile,
    avatarFile: File?,
    avatarVersion: Long,
    fallbackUrl: String?,
    @StringRes statusRes: Int?,
    primaryPinActionFocus: FocusRequester,
    onSetPin: () -> Unit,
    onChangePin: () -> Unit,
    onRemovePin: () -> Unit
) {
    Column {
        Text(
            text = stringResource(R.string.settings_profile),
            style = MaterialTheme.typography.headlineSmall,
            modifier = Modifier.padding(bottom = 24.dp)
        )

        Row(verticalAlignment = Alignment.CenterVertically) {
            ProfileAvatar(
                profileId = profile.id,
                name = profile.name,
                avatarFile = avatarFile,
                avatarVersion = avatarVersion,
                fallbackUrl = fallbackUrl,
                initialsStyle = MaterialTheme.typography.titleLarge,
                modifier = Modifier.size(56.dp)
            )
            Spacer(modifier = Modifier.width(16.dp))
            Column {
                Text(
                    text = profile.name,
                    style = MaterialTheme.typography.titleLarge,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                val details = listOfNotNull(
                    profile.email?.takeIf { !it.equals(profile.name, ignoreCase = true) },
                    profile.credentials.serverUrl
                ).joinToString(" · ")
                if (details.isNotEmpty()) {
                    Text(
                        text = details,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }

        Spacer(modifier = Modifier.height(28.dp))

        Text(
            text = stringResource(R.string.settings_profile_lock),
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(bottom = 6.dp)
        )
        Text(
            text = stringResource(
                if (profile.hasPin) R.string.settings_pin_on_description else R.string.settings_pin_off_description
            ),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(bottom = 12.dp)
        )

        if (profile.hasPin) {
            SettingsActionOption(
                label = stringResource(R.string.pin_change),
                iconRes = R.drawable.ic_lock,
                onClick = onChangePin,
                modifier = Modifier.focusRequester(primaryPinActionFocus)
            )
            SettingsActionOption(
                label = stringResource(R.string.pin_remove),
                iconRes = R.drawable.ic_lock,
                onClick = onRemovePin
            )
        } else {
            SettingsActionOption(
                label = stringResource(R.string.pin_set),
                iconRes = R.drawable.ic_lock,
                onClick = onSetPin,
                modifier = Modifier.focusRequester(primaryPinActionFocus)
            )
        }

        if (statusRes != null) {
            Spacer(modifier = Modifier.height(12.dp))
            Text(
                text = stringResource(statusRes),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.primary
            )
        }
    }
}

@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
private fun SettingsActionOption(
    label: String,
    @DrawableRes iconRes: Int,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        onClick = onClick,
        scale = ClickableSurfaceDefaults.scale(focusedScale = 1.03f),
        colors = ClickableSurfaceDefaults.colors(
            containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f),
            focusedContainerColor = MaterialTheme.colorScheme.onSurface,
            contentColor = MaterialTheme.colorScheme.onSurface,
            focusedContentColor = MaterialTheme.colorScheme.inverseOnSurface
        ),
        shape = ClickableSurfaceDefaults.shape(MaterialTheme.shapes.small),
        modifier = modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp)
    ) {
        Row(
            modifier = Modifier
                .padding(16.dp)
                .fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                painter = painterResource(iconRes),
                contentDescription = null,
                modifier = Modifier.size(20.dp)
            )
            Spacer(modifier = Modifier.width(12.dp))
            Text(
                text = label,
                style = MaterialTheme.typography.bodyLarge
            )
        }
    }
}

@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
private fun ThemeOption(
    theme: AppTheme,
    isSelected: Boolean,
    onClick: () -> Unit
) {
    Surface(
        onClick = onClick,
        scale = ClickableSurfaceDefaults.scale(focusedScale = 1.05f),
        colors = ClickableSurfaceDefaults.colors(
            containerColor = if (isSelected) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surface,
            focusedContainerColor = MaterialTheme.colorScheme.onSurface,
            contentColor = if (isSelected) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurface,
            focusedContentColor = MaterialTheme.colorScheme.inverseOnSurface
        ),
        shape = ClickableSurfaceDefaults.shape(MaterialTheme.shapes.small),
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp)
    ) {
        Row(
            modifier = Modifier
                .padding(16.dp)
                .fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(
                text = stringResource(theme.labelRes()),
                style = MaterialTheme.typography.bodyLarge
            )
            if (isSelected) {
                Icon(
                    painter = painterResource(R.drawable.ic_check),
                    contentDescription = null,
                    // Default tint follows the row's content color, so it stays visible when focused.
                    modifier = Modifier.size(20.dp)
                )
            }
        }
    }
}

@StringRes
private fun AppTheme.labelRes(): Int = when (this) {
    AppTheme.System -> R.string.theme_system
    AppTheme.Light -> R.string.theme_light
    AppTheme.Dark -> R.string.theme_dark
}
