package com.jagapathi.immichtv.ui.settings

import android.content.ActivityNotFoundException
import android.content.Intent
import android.provider.Settings
import androidx.activity.compose.BackHandler
import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.tv.material3.ClickableSurfaceDefaults
import androidx.tv.material3.ExperimentalTvMaterial3Api
import androidx.tv.material3.Icon
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Surface
import androidx.tv.material3.Text
import coil3.SingletonImageLoader
import coil3.compose.LocalPlatformContext
import com.jagapathi.immichtv.R
import com.jagapathi.immichtv.data.AppTheme
import com.jagapathi.immichtv.data.PhotoQuality
import com.jagapathi.immichtv.data.ScreensaverPreferences
import com.jagapathi.immichtv.data.ScreensaverSource
import com.jagapathi.immichtv.data.SlideshowPreferences
import com.jagapathi.immichtv.data.ViewerPreferences
import com.jagapathi.immichtv.model.UserProfile
import com.jagapathi.immichtv.screensaver.ScreensaverScreen
import com.jagapathi.immichtv.ui.components.PinEntryDialog
import com.jagapathi.immichtv.ui.components.ProfileAvatar
import com.jagapathi.immichtv.ui.components.SetPinDialog
import com.jagapathi.immichtv.ui.components.lockoutSeconds
import com.jagapathi.immichtv.ui.components.rememberAvatarFile
import com.jagapathi.immichtv.ui.components.toMessage
import com.jagapathi.immichtv.ui.components.tryRequestFocus
import java.io.File

enum class SettingsCategory(
    @param:StringRes val titleRes: Int,
    @param:DrawableRes val iconRes: Int
) {
    Appearance(R.string.settings_appearance, R.drawable.ic_brush),
    Viewer(R.string.settings_viewer, R.drawable.ic_photo_camera),
    Screensaver(R.string.settings_screensaver, R.drawable.ic_tv),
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
    val viewerPrefs by viewModel.viewerPreferences.collectAsStateWithLifecycle()
    val slideshowPrefs by viewModel.slideshowPreferences.collectAsStateWithLifecycle()
    val screensaverPrefs by viewModel.screensaverPreferences.collectAsStateWithLifecycle()
    val profiles by viewModel.profiles.collectAsStateWithLifecycle()
    val activeProfile by viewModel.activeProfile.collectAsStateWithLifecycle()
    val avatarVersions by viewModel.avatarVersions.collectAsStateWithLifecycle()
    val pinDialog by viewModel.pinDialog.collectAsStateWithLifecycle()
    val isBusy by viewModel.isBusy.collectAsStateWithLifecycle()
    val pinStatusRes by viewModel.pinStatusRes.collectAsStateWithLifecycle()
    val screensaverPreview by viewModel.screensaverPreview.collectAsStateWithLifecycle()

    val categoryFocusRequesters = remember { SettingsCategory.entries.associateWith { FocusRequester() } }
    val primaryPinActionFocus = remember { FocusRequester() }
    val previewButtonFocus = remember { FocusRequester() }
    var previousHasPin by remember { mutableStateOf(activeProfile?.hasPin) }
    var pendingPinRefocus by remember { mutableStateOf(false) }
    var hadScreensaverPreview by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) { categoryFocusRequesters.getValue(selectedCategory).tryRequestFocus() }
    BackHandler(enabled = screensaverPreview == null, onBack = onBackClick)

    // Restore focus onto the Preview button after the preview Dialog window actually detaches.
    LaunchedEffect(screensaverPreview, selectedCategory) {
        if (screensaverPreview != null) {
            hadScreensaverPreview = true
        } else if (hadScreensaverPreview) {
            hadScreensaverPreview = false
            if (selectedCategory == SettingsCategory.Screensaver) {
                if (!previewButtonFocus.tryRequestFocus()) {
                    withFrameNanos { }
                    previewButtonFocus.tryRequestFocus()
                }
            }
        }
    }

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
                .weight(0.36f)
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
        Box(
            modifier = Modifier
                .weight(0.64f)
                .fillMaxHeight()
        ) {
            when (selectedCategory) {
                SettingsCategory.Appearance -> {
                    AppearanceSettings(
                        currentTheme = currentTheme,
                        onThemeSelected = viewModel::setTheme
                    )
                }
                SettingsCategory.Viewer -> {
                    ViewerAndSlideshowSettings(
                        viewer = viewerPrefs,
                        slideshow = slideshowPrefs,
                        onTogglePhotoQuality = viewModel::togglePhotoQuality,
                        onToggleLivePhotoAutoPlay = viewModel::toggleAutoPlayLivePhotos,
                        onCycleInterval = viewModel::cycleSlideshowInterval,
                        onToggleShuffle = viewModel::toggleSlideshowShuffle,
                        onToggleKenBurns = viewModel::toggleSlideshowKenBurns,
                        onToggleCaption = viewModel::toggleSlideshowCaption,
                        onToggleClock = viewModel::toggleSlideshowClock
                    )
                }
                SettingsCategory.Screensaver -> {
                    val context = LocalContext.current
                    val canOpenDreamSettings = remember(context) {
                        Intent(Settings.ACTION_DREAM_SETTINGS).resolveActivity(context.packageManager) != null
                    }
                    val boundProfile = remember(profiles, screensaverPrefs.profileId) {
                        profiles.find { it.id == screensaverPrefs.profileId }
                    }
                    ScreensaverSettingsPane(
                        activeProfile = activeProfile,
                        boundProfile = boundProfile,
                        preferences = screensaverPrefs,
                        canOpenDreamSettings = canOpenDreamSettings,
                        previewButtonFocus = previewButtonFocus,
                        onToggleEnabled = viewModel::toggleScreensaverForActiveProfile,
                        onToggleAllowWhenPinLocked = viewModel::toggleAllowScreensaverWhenPinLocked,
                        onCycleSource = viewModel::cycleScreensaverSource,
                        onCycleInterval = viewModel::cycleScreensaverInterval,
                        onToggleKenBurns = viewModel::toggleScreensaverKenBurns,
                        onToggleClock = viewModel::toggleScreensaverClock,
                        onToggleCaption = viewModel::toggleScreensaverCaption,
                        onPreview = viewModel::startScreensaverPreview,
                        onOpenSystemSettings = {
                            try {
                                context.startActivity(Intent(Settings.ACTION_DREAM_SETTINGS))
                            } catch (_: ActivityNotFoundException) {
                            } catch (_: SecurityException) {
                            }
                        }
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

    screensaverPreview?.let { previewState ->
        val platformContext = LocalPlatformContext.current
        val imageLoader = remember(platformContext) { SingletonImageLoader.get(platformContext) }
        val previewFocus = remember { FocusRequester() }
        Dialog(
            onDismissRequest = viewModel::stopScreensaverPreview,
            properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)
        ) {
            val view = LocalView.current
            DisposableEffect(view) {
                view.keepScreenOn = true
                onDispose { view.keepScreenOn = false }
            }
            LaunchedEffect(Unit) { previewFocus.tryRequestFocus() }
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .focusRequester(previewFocus)
                    .onKeyEvent { event ->
                        if (event.type == KeyEventType.KeyDown && !event.key.isSystemVolumeOrPowerKey()) {
                            viewModel.stopScreensaverPreview()
                            true
                        } else {
                            false
                        }
                    }
                    .focusable()
            ) {
                ScreensaverScreen(
                    feedState = previewState,
                    imageLoader = imageLoader,
                    onRequestRefresh = viewModel::startScreensaverPreview
                )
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

private fun Key.isSystemVolumeOrPowerKey(): Boolean =
    this == Key.VolumeUp ||
        this == Key.VolumeDown ||
        this == Key.VolumeMute ||
        this == Key.Power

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
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.weight(1f)
            ) {
                Icon(
                    painter = painterResource(category.iconRes),
                    contentDescription = null,
                    modifier = Modifier.size(24.dp)
                )
                Spacer(modifier = Modifier.width(16.dp))
                Text(
                    text = stringResource(category.titleRes),
                    style = MaterialTheme.typography.titleMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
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
private fun ViewerAndSlideshowSettings(
    viewer: ViewerPreferences,
    slideshow: SlideshowPreferences,
    onTogglePhotoQuality: () -> Unit,
    onToggleLivePhotoAutoPlay: () -> Unit,
    onCycleInterval: () -> Unit,
    onToggleShuffle: () -> Unit,
    onToggleKenBurns: () -> Unit,
    onToggleCaption: () -> Unit,
    onToggleClock: () -> Unit
) {
    LazyColumn(
        contentPadding = SettingsPanePadding,
        verticalArrangement = Arrangement.spacedBy(6.dp),
        modifier = Modifier.fillMaxSize()
    ) {
        item(key = "header_viewer") {
            Text(
                text = stringResource(R.string.settings_viewer),
                style = MaterialTheme.typography.headlineSmall,
                modifier = Modifier.padding(bottom = 16.dp)
            )
        }
        item(key = "photo_quality") {
            val isFullsize = viewer.photoQuality == PhotoQuality.Fullsize
            SettingsValueOption(
                title = stringResource(R.string.settings_photo_quality),
                value = stringResource(
                    if (isFullsize) R.string.viewer_quality_fullsize else R.string.viewer_quality_preview
                ),
                onClick = onTogglePhotoQuality,
                subtitle = stringResource(
                    if (isFullsize) R.string.settings_photo_quality_fullsize_desc
                    else R.string.settings_photo_quality_preview_desc
                )
            )
        }
        item(key = "live_photo_autoplay") {
            SettingsValueOption(
                title = stringResource(R.string.settings_live_photo_autoplay),
                value = onOffLabel(viewer.autoPlayLivePhotos),
                onClick = onToggleLivePhotoAutoPlay,
                subtitle = stringResource(R.string.settings_live_photo_autoplay_desc)
            )
        }
        item(key = "header_slideshow") {
            Text(
                text = stringResource(R.string.settings_slideshow_section),
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 18.dp, bottom = 4.dp)
            )
        }
        item(key = "slideshow_interval") {
            SettingsValueOption(
                title = stringResource(R.string.settings_slideshow_interval),
                value = stringResource(R.string.slideshow_interval_seconds, slideshow.intervalSeconds),
                onClick = onCycleInterval
            )
        }
        item(key = "slideshow_shuffle") {
            SettingsValueOption(
                title = stringResource(R.string.settings_slideshow_shuffle),
                value = onOffLabel(slideshow.shuffle),
                onClick = onToggleShuffle
            )
        }
        item(key = "slideshow_ken_burns") {
            SettingsValueOption(
                title = stringResource(R.string.settings_slideshow_ken_burns),
                value = onOffLabel(slideshow.kenBurns),
                onClick = onToggleKenBurns
            )
        }
        item(key = "slideshow_caption") {
            SettingsValueOption(
                title = stringResource(R.string.settings_slideshow_caption),
                value = onOffLabel(slideshow.showCaption),
                onClick = onToggleCaption
            )
        }
        item(key = "slideshow_clock") {
            SettingsValueOption(
                title = stringResource(R.string.settings_slideshow_clock),
                value = onOffLabel(slideshow.showClock),
                onClick = onToggleClock
            )
        }
    }
}

@Composable
private fun ScreensaverSettingsPane(
    activeProfile: UserProfile?,
    boundProfile: UserProfile?,
    preferences: ScreensaverPreferences,
    canOpenDreamSettings: Boolean,
    previewButtonFocus: FocusRequester,
    onToggleEnabled: () -> Unit,
    onToggleAllowWhenPinLocked: () -> Unit,
    onCycleSource: () -> Unit,
    onCycleInterval: () -> Unit,
    onToggleKenBurns: () -> Unit,
    onToggleClock: () -> Unit,
    onToggleCaption: () -> Unit,
    onPreview: () -> Unit,
    onOpenSystemSettings: () -> Unit
) {
    val isEnabledForCurrent = activeProfile != null &&
        preferences.enabled &&
        preferences.profileId == activeProfile.id
    val isBoundToOther = activeProfile != null &&
        preferences.enabled &&
        boundProfile != null &&
        boundProfile.id != activeProfile.id

    LazyColumn(
        contentPadding = SettingsPanePadding,
        verticalArrangement = Arrangement.spacedBy(6.dp),
        modifier = Modifier.fillMaxSize()
    ) {
        item(key = "header_screensaver") {
            Text(
                text = stringResource(R.string.settings_screensaver),
                style = MaterialTheme.typography.headlineSmall,
                modifier = Modifier.padding(bottom = 16.dp)
            )
        }
        if (activeProfile != null) {
            item(key = "screensaver_enable") {
                val subtitle = when {
                    isBoundToOther -> stringResource(
                        R.string.screensaver_bound_other_profile,
                        boundProfile.name,
                        activeProfile.name
                    )
                    else -> stringResource(R.string.screensaver_enable_for_profile, activeProfile.name)
                }
                SettingsValueOption(
                    title = stringResource(R.string.screensaver_enable),
                    value = onOffLabel(isEnabledForCurrent),
                    onClick = onToggleEnabled,
                    subtitle = subtitle
                )
            }

            if (isEnabledForCurrent && activeProfile.hasPin) {
                item(key = "screensaver_pin_warning") {
                    Text(
                        text = stringResource(R.string.screensaver_pin_warning),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onErrorContainer,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 4.dp)
                            .background(MaterialTheme.colorScheme.errorContainer, RoundedCornerShape(10.dp))
                            .padding(14.dp)
                    )
                }
                item(key = "screensaver_allow_pin") {
                    SettingsValueOption(
                        title = stringResource(R.string.screensaver_allow_pin_locked),
                        value = onOffLabel(preferences.allowWhenPinLocked),
                        onClick = onToggleAllowWhenPinLocked,
                        subtitle = stringResource(R.string.screensaver_allow_pin_locked_desc)
                    )
                }
            }
        }

        // Only expose source/display controls when screensaver is owned by this profile (or not active for another).
        if (!isBoundToOther) {
            item(key = "screensaver_source") {
                SettingsValueOption(
                    title = stringResource(R.string.screensaver_source),
                    value = stringResource(preferences.source.labelRes()),
                    onClick = onCycleSource
                )
            }
            item(key = "screensaver_interval") {
                SettingsValueOption(
                    title = stringResource(R.string.settings_slideshow_interval),
                    value = stringResource(R.string.slideshow_interval_seconds, preferences.intervalSeconds),
                    onClick = onCycleInterval
                )
            }
            item(key = "screensaver_ken_burns") {
                SettingsValueOption(
                    title = stringResource(R.string.settings_slideshow_ken_burns),
                    value = onOffLabel(preferences.kenBurns),
                    onClick = onToggleKenBurns
                )
            }
            item(key = "screensaver_clock") {
                SettingsValueOption(
                    title = stringResource(R.string.settings_slideshow_clock),
                    value = onOffLabel(preferences.showClock),
                    onClick = onToggleClock
                )
            }
            item(key = "screensaver_caption") {
                SettingsValueOption(
                    title = stringResource(R.string.settings_slideshow_caption),
                    value = onOffLabel(preferences.showCaption),
                    onClick = onToggleCaption
                )
            }
        }

        if (activeProfile != null) {
            item(key = "screensaver_preview") {
                Spacer(modifier = Modifier.height(8.dp))
                SettingsActionOption(
                    label = stringResource(R.string.screensaver_preview),
                    iconRes = R.drawable.ic_slideshow,
                    onClick = onPreview,
                    modifier = Modifier.focusRequester(previewButtonFocus)
                )
            }
        }
        if (canOpenDreamSettings) {
            item(key = "screensaver_system_settings") {
                SettingsActionOption(
                    label = stringResource(R.string.screensaver_open_system_settings),
                    iconRes = R.drawable.ic_tv,
                    onClick = onOpenSystemSettings
                )
            }
        }
        item(key = "screensaver_hint") {
            Text(
                text = stringResource(R.string.screensaver_system_settings_hint),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 6.dp)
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
private fun SettingsValueOption(
    title: String,
    value: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    subtitle: String? = null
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
            .padding(vertical = 2.dp)
    ) {
        Row(
            modifier = Modifier
                .padding(horizontal = 16.dp, vertical = 14.dp)
                .fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Column(modifier = Modifier.weight(1f).padding(end = 16.dp)) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.bodyLarge
                )
                if (!subtitle.isNullOrBlank()) {
                    Text(
                        text = subtitle,
                        style = MaterialTheme.typography.bodySmall,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(top = 2.dp)
                    )
                }
            }
            Text(
                text = value,
                style = MaterialTheme.typography.labelLarge,
                maxLines = 1,
                softWrap = false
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

@Composable
private fun onOffLabel(enabled: Boolean): String =
    stringResource(if (enabled) R.string.settings_on else R.string.settings_off)

@StringRes
private fun AppTheme.labelRes(): Int = when (this) {
    AppTheme.System -> R.string.theme_system
    AppTheme.Light -> R.string.theme_light
    AppTheme.Dark -> R.string.theme_dark
}

@StringRes
private fun ScreensaverSource.labelRes(): Int = when (this) {
    ScreensaverSource.Favorites -> R.string.screensaver_source_favorites
    ScreensaverSource.Recent -> R.string.screensaver_source_recent
    ScreensaverSource.All -> R.string.screensaver_source_all
}

private val SettingsPanePadding = PaddingValues(start = 10.dp, end = 10.dp, top = 4.dp, bottom = 32.dp)
