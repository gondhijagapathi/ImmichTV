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
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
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
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.tv.material3.Button
import androidx.tv.material3.ClickableSurfaceDefaults
import androidx.tv.material3.ExperimentalTvMaterial3Api
import androidx.tv.material3.Icon
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Surface
import androidx.tv.material3.SurfaceDefaults
import androidx.tv.material3.Text
import coil3.SingletonImageLoader
import coil3.compose.LocalPlatformContext
import com.jagapathi.immichtv.R
import com.jagapathi.immichtv.data.AppTheme
import com.jagapathi.immichtv.data.CoilMediaCacheManager
import com.jagapathi.immichtv.data.PhotoQuality
import com.jagapathi.immichtv.data.ScreensaverPreferences
import com.jagapathi.immichtv.data.ScreensaverSource
import com.jagapathi.immichtv.data.SlideshowPreferences
import com.jagapathi.immichtv.data.ViewerPreferences
import com.jagapathi.immichtv.model.AuthMethod
import com.jagapathi.immichtv.model.UserProfile
import com.jagapathi.immichtv.network.UpdateCheckResult
import com.jagapathi.immichtv.screensaver.ScreensaverScreen
import com.jagapathi.immichtv.ui.components.CustomHeadersDialog
import com.jagapathi.immichtv.ui.components.PinEntryDialog
import com.jagapathi.immichtv.ui.components.ProfileAvatar
import com.jagapathi.immichtv.ui.components.QrCodeBox
import com.jagapathi.immichtv.ui.components.SetPinDialog
import com.jagapathi.immichtv.ui.components.asString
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
    Profile(R.string.settings_profile, R.drawable.ic_account_circle),
    About(R.string.settings_about, R.drawable.ic_info)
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
    val diagnosticsState by viewModel.diagnosticsState.collectAsStateWithLifecycle()
    val cacheSizeBytes by viewModel.cacheSizeBytes.collectAsStateWithLifecycle()
    val isClearingCache by viewModel.isClearingCache.collectAsStateWithLifecycle()
    val cacheStatusRes by viewModel.cacheStatusRes.collectAsStateWithLifecycle()
    val updateState by viewModel.updateState.collectAsStateWithLifecycle()

    var showCustomHeadersDialog by remember { mutableStateOf(false) }
    var updateQrInfo by remember { mutableStateOf<UpdateCheckResult.UpdateAvailable?>(null) }

    val categoryFocusRequesters = remember { SettingsCategory.entries.associateWith { FocusRequester() } }
    val primaryPinActionFocus = remember { FocusRequester() }
    val customHeadersButtonFocus = remember { FocusRequester() }
    val previewButtonFocus = remember { FocusRequester() }
    val updateQrButtonFocus = remember { FocusRequester() }
    var previousHasPin by remember { mutableStateOf(activeProfile?.hasPin) }
    var pendingPinRefocus by remember { mutableStateOf(false) }
    var hadScreensaverPreview by remember { mutableStateOf(false) }
    var hadCustomHeadersDialog by remember { mutableStateOf(false) }
    var hadUpdateQrDialog by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) { categoryFocusRequesters.getValue(selectedCategory).tryRequestFocus() }
    LaunchedEffect(selectedCategory) {
        if (selectedCategory == SettingsCategory.About) {
            viewModel.refreshCacheSize()
        }
    }
    BackHandler(
        enabled = screensaverPreview == null && !showCustomHeadersDialog && updateQrInfo == null,
        onBack = onBackClick
    )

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

    LaunchedEffect(showCustomHeadersDialog, selectedCategory) {
        if (showCustomHeadersDialog) {
            hadCustomHeadersDialog = true
        } else if (hadCustomHeadersDialog) {
            hadCustomHeadersDialog = false
            if (selectedCategory == SettingsCategory.Profile) {
                if (!customHeadersButtonFocus.tryRequestFocus()) {
                    withFrameNanos { }
                    customHeadersButtonFocus.tryRequestFocus()
                }
            }
        }
    }

    LaunchedEffect(updateQrInfo, selectedCategory) {
        if (updateQrInfo != null) {
            hadUpdateQrDialog = true
        } else if (hadUpdateQrDialog) {
            hadUpdateQrDialog = false
            if (selectedCategory == SettingsCategory.About) {
                if (!updateQrButtonFocus.tryRequestFocus()) {
                    withFrameNanos { }
                    updateQrButtonFocus.tryRequestFocus()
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
            if (!primaryPinActionFocus.tryRequestFocus()) {
                withFrameNanos { }
                primaryPinActionFocus.tryRequestFocus()
            }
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
                .verticalScroll(rememberScrollState())
        ) {
            Text(
                text = stringResource(R.string.settings),
                style = MaterialTheme.typography.headlineMedium,
                modifier = Modifier.padding(bottom = 24.dp)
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
                            customHeadersButtonFocus = customHeadersButtonFocus,
                            onSetPin = viewModel::onSetPinClick,
                            onChangePin = viewModel::onChangePinClick,
                            onRemovePin = viewModel::onRemovePinClick,
                            onEditCustomHeaders = { showCustomHeadersDialog = true }
                        )
                    }
                }
                SettingsCategory.About -> {
                    AboutAndDiagnosticsSettings(
                        activeProfile = activeProfile,
                        diagnosticsState = diagnosticsState,
                        cacheSizeBytes = cacheSizeBytes,
                        isClearingCache = isClearingCache,
                        cacheStatusRes = cacheStatusRes,
                        appVersionName = viewModel.appVersionName,
                        appVersionCode = viewModel.appVersionCode,
                        isUpdateCheckEnabled = viewModel.isUpdateCheckEnabled,
                        updateState = updateState,
                        updateQrButtonFocus = updateQrButtonFocus,
                        onTestConnection = viewModel::runConnectionDiagnostics,
                        onClearCache = viewModel::clearPhotoCache,
                        onCheckForUpdates = viewModel::checkForUpdates,
                        onShowUpdateQr = { updateQrInfo = it }
                    )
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

    if (showCustomHeadersDialog) {
        val profile = activeProfile
        if (profile != null) {
            CustomHeadersDialog(
                headers = profile.credentials.customHeaders,
                onAddHeader = viewModel::addActiveProfileCustomHeader,
                onRemoveHeader = viewModel::removeActiveProfileCustomHeader,
                onDismiss = { showCustomHeadersDialog = false }
            )
        } else {
            showCustomHeadersDialog = false
        }
    }

    updateQrInfo?.let { update ->
        UpdateReleaseQrDialog(
            update = update,
            onDismiss = { updateQrInfo = null }
        )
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
    customHeadersButtonFocus: FocusRequester,
    onSetPin: () -> Unit,
    onChangePin: () -> Unit,
    onRemovePin: () -> Unit,
    onEditCustomHeaders: () -> Unit
) {
    val authMethodLabel = stringResource(
        if (profile.credentials.authMethod == AuthMethod.ApiKey) {
            R.string.settings_auth_method_api_key
        } else {
            R.string.settings_auth_method_session
        }
    )
    val customHeaders = profile.credentials.customHeaders
    val customHeadersSummary = if (customHeaders.isEmpty()) {
        stringResource(R.string.settings_custom_headers_none)
    } else {
        val countLabel = pluralStringResource(
            R.plurals.settings_custom_headers_summary,
            customHeaders.size,
            customHeaders.size
        )
        // Show header names only, never secret values.
        "$countLabel (${customHeaders.joinToString(", ") { it.name }})"
    }

    val listState = rememberLazyListState()
    LaunchedEffect(statusRes) {
        if (statusRes != null) {
            withFrameNanos { }
            val statusIndex = listState.layoutInfo.totalItemsCount - 1
            if (statusIndex >= 0) {
                listState.ensureItemVisible(
                    index = statusIndex,
                    anchorIndex = (statusIndex - 1).coerceAtLeast(0)
                )
            }
        }
    }

    LazyColumn(
        state = listState,
        contentPadding = SettingsPanePadding,
        verticalArrangement = Arrangement.spacedBy(6.dp),
        modifier = Modifier.fillMaxSize()
    ) {
        item(key = "header_profile") {
            Text(
                text = stringResource(R.string.settings_profile),
                style = MaterialTheme.typography.headlineSmall,
                modifier = Modifier.padding(bottom = 18.dp)
            )
        }

        item(key = "profile_identity") {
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
                    Text(
                        text = authMethodLabel,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(top = 2.dp)
                    )
                }
            }
        }

        item(key = "pin_header") {
            Spacer(modifier = Modifier.height(18.dp))
            Text(
                text = stringResource(R.string.settings_profile_lock),
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(bottom = 4.dp)
            )
            Text(
                text = stringResource(
                    if (profile.hasPin) R.string.settings_pin_on_description else R.string.settings_pin_off_description
                ),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(bottom = 6.dp)
            )
        }

        if (profile.hasPin) {
            item(key = "pin_change") {
                SettingsActionOption(
                    label = stringResource(R.string.pin_change),
                    iconRes = R.drawable.ic_lock,
                    onClick = onChangePin,
                    modifier = Modifier.focusRequester(primaryPinActionFocus)
                )
            }
            item(key = "pin_remove") {
                SettingsActionOption(
                    label = stringResource(R.string.pin_remove),
                    iconRes = R.drawable.ic_lock,
                    onClick = onRemovePin
                )
            }
        } else {
            item(key = "pin_set") {
                SettingsActionOption(
                    label = stringResource(R.string.pin_set),
                    iconRes = R.drawable.ic_lock,
                    onClick = onSetPin,
                    modifier = Modifier.focusRequester(primaryPinActionFocus)
                )
            }
        }

        item(key = "custom_headers_section") {
            Spacer(modifier = Modifier.height(14.dp))
            Text(
                text = stringResource(R.string.settings_custom_headers_section),
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(bottom = 4.dp)
            )
            Text(
                text = customHeadersSummary,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(bottom = 6.dp)
            )
        }

        item(key = "custom_headers_edit") {
            SettingsActionOption(
                label = stringResource(R.string.settings_edit_custom_headers),
                iconRes = R.drawable.ic_tune,
                onClick = onEditCustomHeaders,
                modifier = Modifier.focusRequester(customHeadersButtonFocus)
            )
        }

        if (statusRes != null) {
            item(key = "profile_status") {
                Spacer(modifier = Modifier.height(6.dp))
                Text(
                    text = stringResource(statusRes),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.primary
                )
            }
        }
    }
}

@Composable
private fun AboutAndDiagnosticsSettings(
    activeProfile: UserProfile?,
    diagnosticsState: DiagnosticsUiState,
    cacheSizeBytes: Long?,
    isClearingCache: Boolean,
    @StringRes cacheStatusRes: Int?,
    appVersionName: String,
    appVersionCode: Int,
    isUpdateCheckEnabled: Boolean,
    updateState: UpdateUiState,
    updateQrButtonFocus: FocusRequester,
    onTestConnection: () -> Unit,
    onClearCache: () -> Unit,
    onCheckForUpdates: () -> Unit,
    onShowUpdateQr: (UpdateCheckResult.UpdateAvailable) -> Unit
) {
    val listState = rememberLazyListState()
    val hasDiagResult = activeProfile != null && diagnosticsState is DiagnosticsUiState.Completed
    val hasStorageStatus = cacheStatusRes != null
    val hasUpdateResult = isUpdateCheckEnabled && updateState is UpdateUiState.Completed

    val diagResultIndex = if (hasDiagResult) 3 else -1
    val storageSectionIndex = 1 + (if (activeProfile != null) 2 else 0) + (if (hasDiagResult) 1 else 0)
    val storageStatusIndex = if (hasStorageStatus) storageSectionIndex + 2 else -1
    val updateSectionIndex = storageSectionIndex + 2 + (if (hasStorageStatus) 1 else 0)
    val updateResultIndex = if (hasUpdateResult) updateSectionIndex + 2 else -1

    LaunchedEffect(diagnosticsState) {
        if (hasDiagResult) {
            listState.ensureItemVisible(index = diagResultIndex, anchorIndex = diagResultIndex - 1)
        }
    }
    LaunchedEffect(cacheStatusRes) {
        if (hasStorageStatus) {
            listState.ensureItemVisible(index = storageStatusIndex, anchorIndex = storageStatusIndex - 1)
        }
    }
    LaunchedEffect(updateState) {
        if (hasUpdateResult) {
            listState.ensureItemVisible(index = updateResultIndex, anchorIndex = updateResultIndex - 1)
        }
    }

    LazyColumn(
        state = listState,
        contentPadding = SettingsPanePadding,
        verticalArrangement = Arrangement.spacedBy(6.dp),
        modifier = Modifier.fillMaxSize()
    ) {
        item(key = "header_about") {
            Text(
                text = stringResource(R.string.settings_about),
                style = MaterialTheme.typography.headlineSmall,
                modifier = Modifier.padding(bottom = 14.dp)
            )
        }

        if (activeProfile != null) {
            item(key = "diag_section") {
                Text(
                    text = stringResource(R.string.settings_diagnostics_section),
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(bottom = 4.dp)
                )
                Text(
                    text = activeProfile.credentials.serverUrl,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(bottom = 6.dp)
                )
            }

            item(key = "diag_action") {
                SettingsActionOption(
                    label = stringResource(
                        if (diagnosticsState is DiagnosticsUiState.Testing) {
                            R.string.settings_diagnostics_testing
                        } else {
                            R.string.settings_diagnostics_test
                        }
                    ),
                    iconRes = R.drawable.ic_network_check,
                    onClick = onTestConnection
                )
            }

            if (diagnosticsState is DiagnosticsUiState.Completed) {
                item(key = "diag_result") {
                    val res = diagnosticsState.result
                    val isOk = res.reachable && res.authenticatedUser != null
                    val containerColor = if (isOk) {
                        MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.65f)
                    } else {
                        MaterialTheme.colorScheme.errorContainer
                    }
                    val textColor = if (isOk) {
                        MaterialTheme.colorScheme.onSurface
                    } else {
                        MaterialTheme.colorScheme.onErrorContainer
                    }
                    Column(
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 4.dp)
                            .background(containerColor, RoundedCornerShape(10.dp))
                            .padding(14.dp)
                    ) {
                        if (res.reachable) {
                            Text(
                                text = stringResource(
                                    R.string.settings_diagnostics_connected,
                                    res.latencyMs ?: 0L
                                ),
                                style = MaterialTheme.typography.titleSmall,
                                color = textColor
                            )
                            res.serverVersion?.let { ver ->
                                Text(
                                    text = stringResource(R.string.settings_diagnostics_server_version, ver),
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = textColor
                                )
                            }
                            if (res.authenticatedUser != null) {
                                val typeLabel = stringResource(
                                    if (res.authMethod == AuthMethod.ApiKey) {
                                        R.string.settings_diagnostics_auth_type_api_key
                                    } else {
                                        R.string.settings_diagnostics_auth_type_session
                                    }
                                )
                                Text(
                                    text = stringResource(
                                        R.string.settings_diagnostics_auth_ok,
                                        res.authenticatedUser,
                                        typeLabel
                                    ),
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = textColor
                                )
                            } else if (res.errorMessage != null) {
                                Text(
                                    text = stringResource(
                                        R.string.settings_diagnostics_auth_failed,
                                        res.errorMessage.asString()
                                    ),
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = textColor
                                )
                            }
                        } else if (res.errorMessage != null) {
                            Text(
                                text = stringResource(
                                    R.string.settings_diagnostics_unreachable,
                                    res.errorMessage.asString()
                                ),
                                style = MaterialTheme.typography.bodyMedium,
                                color = textColor
                            )
                        }
                    }
                }
            }
        }

        item(key = "storage_section") {
            Spacer(modifier = Modifier.height(14.dp))
            Text(
                text = stringResource(R.string.settings_storage_section),
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(bottom = 4.dp)
            )
            val sizeText = cacheSizeBytes?.let { CoilMediaCacheManager.formatByteSize(it) } ?: "…"
            Text(
                text = "${stringResource(R.string.settings_cache_size)}: $sizeText",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(bottom = 6.dp)
            )
        }

        item(key = "storage_clear") {
            SettingsActionOption(
                label = stringResource(R.string.settings_cache_clear),
                iconRes = R.drawable.ic_storage,
                onClick = { if (!isClearingCache) onClearCache() }
            )
        }

        if (cacheStatusRes != null) {
            item(key = "storage_status") {
                Text(
                    text = stringResource(cacheStatusRes),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.primary
                )
            }
        }

        item(key = "app_section") {
            Spacer(modifier = Modifier.height(14.dp))
            Text(
                text = stringResource(
                    if (isUpdateCheckEnabled) R.string.settings_app_section else R.string.settings_app_section_about
                ),
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(bottom = 4.dp)
            )
            Text(
                text = stringResource(R.string.settings_app_version, appVersionName, appVersionCode),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(bottom = 6.dp)
            )
        }

        if (isUpdateCheckEnabled) {
            item(key = "update_check") {
                SettingsActionOption(
                    label = stringResource(
                        if (updateState is UpdateUiState.Checking) {
                            R.string.settings_update_checking
                        } else {
                            R.string.settings_update_check
                        }
                    ),
                    iconRes = R.drawable.ic_system_update,
                    onClick = onCheckForUpdates
                )
            }

            if (updateState is UpdateUiState.Completed) {
                item(key = "update_result") {
                    when (val res = updateState.result) {
                        is UpdateCheckResult.UpToDate -> {
                            Text(
                                text = stringResource(R.string.settings_update_up_to_date, res.currentVersion),
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.padding(top = 4.dp)
                            )
                        }
                        is UpdateCheckResult.UpdateAvailable -> {
                            Column(
                                verticalArrangement = Arrangement.spacedBy(8.dp),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(vertical = 4.dp)
                                    .background(
                                        MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.6f),
                                        RoundedCornerShape(10.dp)
                                    )
                                    .padding(14.dp)
                            ) {
                                Text(
                                    text = stringResource(R.string.settings_update_available, res.latestTag),
                                    style = MaterialTheme.typography.titleSmall,
                                    color = MaterialTheme.colorScheme.onPrimaryContainer
                                )
                                res.releaseNotes?.let { notes ->
                                    Text(
                                        text = notes,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onPrimaryContainer,
                                        maxLines = 4,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                                SettingsActionOption(
                                    label = stringResource(R.string.settings_update_show_qr),
                                    iconRes = R.drawable.ic_qr_code,
                                    onClick = { onShowUpdateQr(res) },
                                    modifier = Modifier.focusRequester(updateQrButtonFocus)
                                )
                            }
                        }
                        is UpdateCheckResult.Error -> {
                            Text(
                                text = stringResource(R.string.settings_update_error, res.message.asString()),
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.error,
                                modifier = Modifier.padding(top = 4.dp)
                            )
                        }
                    }
                }
            }

            item(key = "update_privacy_hint") {
                Text(
                    text = stringResource(R.string.settings_update_privacy_hint),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 4.dp)
                )
            }
        }
    }
}

private suspend fun LazyListState.ensureItemVisible(index: Int, anchorIndex: Int = index) {
    withFrameNanos { }
    val info = layoutInfo
    val item = info.visibleItemsInfo.find { it.index == index }
    val fullyVisible = item != null &&
        item.offset >= info.viewportStartOffset &&
        item.offset + item.size <= info.viewportEndOffset
    if (!fullyVisible && anchorIndex in 0 until info.totalItemsCount) {
        animateScrollToItem(anchorIndex)
    }
}

@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
private fun UpdateReleaseQrDialog(
    update: UpdateCheckResult.UpdateAvailable,
    onDismiss: () -> Unit
) {
    val closeFocus = remember { FocusRequester() }
    LaunchedEffect(Unit) { closeFocus.tryRequestFocus() }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            shape = RoundedCornerShape(16.dp),
            colors = SurfaceDefaults.colors(containerColor = MaterialTheme.colorScheme.surface),
            modifier = Modifier
                .widthIn(min = 480.dp, max = 660.dp)
                .padding(24.dp)
        ) {
            Column(modifier = Modifier.padding(28.dp)) {
                Text(
                    text = stringResource(R.string.settings_update_qr_title, update.latestTag),
                    style = MaterialTheme.typography.headlineSmall
                )
                Spacer(modifier = Modifier.height(14.dp))
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(24.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    QrCodeBox(
                        content = update.releaseUrl,
                        contentDescription = stringResource(R.string.settings_update_qr_content_description),
                        modifier = Modifier.size(180.dp)
                    )
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = stringResource(R.string.settings_update_qr_subtitle),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Spacer(modifier = Modifier.height(10.dp))
                        Text(
                            text = update.releaseUrl,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.primary
                        )
                    }
                }
                Spacer(modifier = Modifier.height(20.dp))
                Row(
                    horizontalArrangement = Arrangement.End,
                    modifier = Modifier.fillMaxWidth()
                ) {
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
