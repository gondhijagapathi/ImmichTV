package com.jagapathi.immichtv.ui.timeline

import android.graphics.Bitmap
import android.text.format.DateFormat
import androidx.activity.compose.BackHandler
import androidx.annotation.OptIn
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.common.util.Util
import androidx.media3.ui.compose.state.rememberErrorState
import androidx.media3.ui.compose.state.rememberPlayPauseButtonState
import androidx.tv.material3.Icon
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import coil3.ImageLoader
import coil3.PlatformContext
import coil3.SingletonImageLoader
import coil3.asImage
import coil3.compose.AsyncImage
import coil3.compose.LocalPlatformContext
import coil3.memory.MemoryCache
import coil3.request.Disposable
import coil3.request.ImageRequest
import coil3.request.allowRgb565
import coil3.request.crossfade
import coil3.size.Precision
import coil3.size.Scale
import coil3.size.Size as CoilSize
import com.jagapathi.immichtv.R
import com.jagapathi.immichtv.data.PhotoQuality
import com.jagapathi.immichtv.data.SlideshowPreferences
import com.jagapathi.immichtv.data.ViewerPreferences
import com.jagapathi.immichtv.model.ImmichAssetDetailDto
import com.jagapathi.immichtv.network.toUserMessage
import com.jagapathi.immichtv.ui.components.UiText
import com.jagapathi.immichtv.ui.components.tryRequestFocus
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import java.text.NumberFormat
import java.util.Date

/**
 * Shows one asset at a time over the whole screen, playing videos, Live Photos, stacked shots,
 * EXIF details, 4K fullsize images, and full-screen TV slideshows. Back closes overlays first, then
 * closes the viewer and reports where it ended up so the grid can focus that photo.
 */
@OptIn(UnstableApi::class)
@Composable
internal fun AssetViewer(
    layout: TimelineLayout,
    startPosition: AssetPosition,
    formats: TimelineDateFormats,
    thumbnailUrl: (assetId: String) -> String?,
    previewUrl: (assetId: String) -> String?,
    videoUrl: (assetId: String) -> String?,
    createPlayer: () -> Player,
    onLoadMonth: (month: Int) -> Unit,
    onDismiss: (lastPosition: AssetPosition) -> Unit,
    onPositionChanged: ((AssetPosition) -> Unit)? = null,
    fullsizeUrl: ((assetId: String) -> String?)? = null,
    viewerPreferences: ViewerPreferences = ViewerPreferences(),
    slideshowPreferences: SlideshowPreferences = SlideshowPreferences(),
    onUpdateSlideshowPreferences: (((SlideshowPreferences) -> SlideshowPreferences) -> Unit)? = null,
    loadAssetInfo: (suspend (assetId: String) -> ImmichAssetDetailDto)? = null,
    loadStack: (suspend (stackId: String) -> List<TimelineAsset>)? = null,
    startInSlideshow: Boolean = false
) {
    val context = LocalPlatformContext.current
    val imageLoader = remember(context) { SingletonImageLoader.get(context) }
    val windowSize = LocalWindowInfo.current.containerSize
    val viewerSize = remember(windowSize) {
        CoilSize(windowSize.width.coerceAtLeast(1), windowSize.height.coerceAtLeast(1))
    }
    val useFullsize = viewerPreferences.photoQuality == PhotoQuality.Fullsize && fullsizeUrl != null
    val effectivePhotoUrl: (String) -> String? = remember(viewerPreferences.photoQuality, fullsizeUrl, previewUrl) {
        val fullProvider = fullsizeUrl
        if (viewerPreferences.photoQuality == PhotoQuality.Fullsize && fullProvider != null) {
            { id -> fullProvider(id) ?: previewUrl(id) }
        } else {
            previewUrl
        }
    }

    var requestedPosition by remember { mutableStateOf(startPosition) }
    // The month may turn out smaller than the server's count once it loads.
    val position = layout.coerce(requestedPosition)
    val baseAsset = layout.assetAt(position)

    // Stack browsing state: keyed per base asset / stackId so switching stacks never shows stale items.
    val stackId = baseAsset?.stackId
    val stackCount = baseAsset?.stackCount ?: 0
    var isStackStripOpen by remember(baseAsset?.id) { mutableStateOf(false) }
    var selectedStackAsset by remember(baseAsset?.id) { mutableStateOf<TimelineAsset?>(null) }
    var stackLoadState by remember(stackId) { mutableStateOf<StackLoadState>(StackLoadState.Loading) }
    var stackRetryTick by remember(stackId) { mutableIntStateOf(0) }
    val stackCache = remember { LinkedHashMap<String, List<TimelineAsset>>() }

    val displayAsset = selectedStackAsset ?: baseAsset
    val isVideo = displayAsset?.isImage == false
    val hasLivePhoto = displayAsset?.isImage == true && displayAsset.livePhotoVideoId != null

    // Slideshow state.
    val slideshowOrder = remember { SlideshowOrder() }
    var isSlideshowActive by remember { mutableStateOf(startInSlideshow && layout.assetCount > 1) }
    var isSlideshowPaused by remember { mutableStateOf(false) }
    var slideTimerResetTick by remember { mutableIntStateOf(0) }
    var slideshowDirection by remember { mutableIntStateOf(0) }
    LaunchedEffect(startInSlideshow) {
        if (startInSlideshow && layout.assetCount > 1) {
            slideshowOrder.reset(layout.overallIndexOf(position))
        }
    }

    // EXIF / Info drawer state with bounded per-session cache.
    var isInfoOpen by remember { mutableStateOf(false) }
    var detailState by remember { mutableStateOf<AssetDetailState>(AssetDetailState.Idle) }
    var detailRetryTick by remember { mutableIntStateOf(0) }
    val detailCache = remember { LinkedHashMap<String, ImmichAssetDetailDto>() }

    // Live Photo motion clip playback state.
    var isPlayingLivePhoto by remember(displayAsset?.id) { mutableStateOf(false) }
    LaunchedEffect(displayAsset?.id, hasLivePhoto, viewerPreferences.autoPlayLivePhotos, isSlideshowActive) {
        if (hasLivePhoto && viewerPreferences.autoPlayLivePhotos && !isSlideshowActive) {
            // Brief settle delay avoids spinning up ExoPlayer when stepping rapidly across photos.
            delay(LivePhotoAutoPlayDelayMillis)
            isPlayingLivePhoto = true
        } else if (isSlideshowActive) {
            isPlayingLivePhoto = false
        }
    }

    val previous = layout.positionBefore(position)
    val next = layout.positionAfter(position)

    // Created lazily on the first video or Live Photo, so photo-only browsing doesn't spin up ExoPlayer.
    var player by remember { mutableStateOf<Player?>(null) }
    var preparedVideoUri by remember { mutableStateOf<String?>(null) }
    var pendingAutoPlayUri by remember { mutableStateOf<String?>(null) }
    var livePhotoStartedPlayback by remember(displayAsset?.id) { mutableStateOf(false) }
    DisposableEffect(player) {
        val current = player
        onDispose { current?.release() }
    }
    val activeVideoUri = when {
        displayAsset == null -> null
        isVideo -> videoUrl(displayAsset.id)
        isPlayingLivePhoto && !isSlideshowActive -> displayAsset.livePhotoVideoId?.let(videoUrl)
        else -> null
    }
    val slideshowPausedNow by rememberUpdatedState(isSlideshowActive && isSlideshowPaused)
    LaunchedEffect(activeVideoUri) {
        preparedVideoUri = null
        pendingAutoPlayUri = null
        livePhotoStartedPlayback = false
        if (activeVideoUri == null) {
            player?.stop()
            player?.clearMediaItems()
        } else {
            val active = player ?: createPlayer().also { player = it }
            val item = MediaItem.Builder()
                .setMediaId(activeVideoUri)
                .setUri(activeVideoUri)
                .build()
            // Keep playWhenReady=false while preparing so MediaCodecVideoRenderer doesn't start
            // audio or discard opening frames on PlaceholderSurface before the chosen surface attaches.
            active.pause()
            active.setMediaItem(item)
            active.prepare()
            preparedVideoUri = activeVideoUri
            if (!slideshowPausedNow) {
                pendingAutoPlayUri = activeVideoUri
            }
        }
    }
    // Sync slideshow pause/resume with video playback, including after switching between videos.
    LaunchedEffect(isSlideshowActive, isSlideshowPaused, isVideo, activeVideoUri, player) {
        if (isSlideshowActive && isVideo && activeVideoUri != null) {
            val active = player ?: return@LaunchedEffect
            if (isSlideshowPaused) {
                pendingAutoPlayUri = null
                active.pause()
            } else if (pendingAutoPlayUri == null) {
                active.play()
            }
        }
    }
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) {
        pendingAutoPlayUri = null
        player?.pause()
        isPlayingLivePhoto = false
        if (isSlideshowActive) isSlideshowPaused = true
    }

    val playPause = player?.let { rememberPlayPauseButtonState(it) }
    val showPlay = playPause?.showPlay ?: false
    val playbackState = player?.let { rememberPlaybackState(it) } ?: Player.STATE_IDLE
    val playerError = player?.let { rememberErrorState(it).error }
    val isCurrentMediaPrepared = activeVideoUri != null &&
        preparedVideoUri == activeVideoUri &&
        player?.currentMediaItem?.mediaId == activeVideoUri

    // Safety fallback so playback still starts if a stream has no video surface events (e.g. audio-only).
    LaunchedEffect(pendingAutoPlayUri, isCurrentMediaPrepared, playbackState) {
        val pending = pendingAutoPlayUri ?: return@LaunchedEffect
        if (!isCurrentMediaPrepared || playbackState != Player.STATE_READY) return@LaunchedEffect
        delay(VideoSurfaceReadyFallbackMillis)
        if (pendingAutoPlayUri == pending && !slideshowPausedNow) {
            pendingAutoPlayUri = null
            player?.play()
        }
    }

    // Return cleanly to the high-resolution still when a Live Photo clip finishes, fails, or is paused
    // externally (e.g. audio focus loss from Google Assistant).
    LaunchedEffect(
        isPlayingLivePhoto,
        isCurrentMediaPrepared,
        playbackState,
        playerError,
        showPlay,
        pendingAutoPlayUri
    ) {
        if (!isPlayingLivePhoto || !isCurrentMediaPrepared) return@LaunchedEffect
        if (!showPlay) {
            livePhotoStartedPlayback = true
        }
        val pausedAfterStart = pendingAutoPlayUri == null &&
            showPlay &&
            (livePhotoStartedPlayback || playbackState == Player.STATE_READY)
        if (playbackState == Player.STATE_ENDED || playerError != null || pausedAfterStart) {
            isPlayingLivePhoto = false
        }
    }

    // Lazy EXIF fetch only when the Info drawer is open.
    val currentLoadAssetInfo by rememberUpdatedState(loadAssetInfo)
    LaunchedEffect(isInfoOpen, displayAsset?.id, detailRetryTick) {
        val assetId = displayAsset?.id
        val loader = currentLoadAssetInfo
        if (!isInfoOpen || assetId == null || loader == null) {
            detailState = AssetDetailState.Idle
            return@LaunchedEffect
        }
        detailCache[assetId]?.let { cached ->
            detailState = AssetDetailState.Loaded(cached)
            return@LaunchedEffect
        }
        detailState = AssetDetailState.Loading
        try {
            val detail = loader(assetId)
            putBounded(detailCache, assetId, detail, MaxSessionCacheEntries)
            detailState = AssetDetailState.Loaded(detail)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            detailState = AssetDetailState.Error(UiText(R.string.viewer_details_error, e.toUserMessage()))
        }
    }

    // Lazy stack fetch only when the Stack Strip is opened.
    val currentLoadStack by rememberUpdatedState(loadStack)
    LaunchedEffect(isStackStripOpen, stackId, stackRetryTick) {
        val loader = currentLoadStack
        if (!isStackStripOpen || stackId == null || loader == null) return@LaunchedEffect
        stackCache[stackId]?.let { cached ->
            stackLoadState = StackLoadState.Loaded(stackId, cached)
            return@LaunchedEffect
        }
        stackLoadState = StackLoadState.Loading
        try {
            val assets = loader(stackId)
            putBounded(stackCache, stackId, assets, MaxSessionCacheEntries)
            stackLoadState = StackLoadState.Loaded(stackId, assets)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            stackLoadState = StackLoadState.Error(UiText(R.string.stack_error, e.toUserMessage()))
        }
    }

    // Bumped to show the details again and restart the timer that hides them.
    var detailsShownAt by remember { mutableIntStateOf(0) }
    var showDetails by remember { mutableStateOf(!startInSlideshow) }
    // Keep details visible when a video is paused/ended, slideshow is paused, or stack strip is open.
    val keepDetails = (isVideo && showPlay && pendingAutoPlayUri == null && !isSlideshowActive) ||
        (isSlideshowActive && isSlideshowPaused) ||
        isStackStripOpen
    LaunchedEffect(detailsShownAt, keepDetails, isSlideshowActive) {
        if (isSlideshowActive && detailsShownAt == 0 && !keepDetails) {
            showDetails = false
            return@LaunchedEffect
        }
        showDetails = true
        if (keepDetails) return@LaunchedEffect
        delay(DetailsVisibleMillis)
        showDetails = false
    }

    LaunchedEffect(layout.assetCount) {
        if (layout.assetCount == 0) onDismiss(position)
    }
    LaunchedEffect(position) {
        onPositionChanged?.invoke(position)
    }
    LaunchedEffect(position.month, baseAsset == null) {
        if (baseAsset == null) onLoadMonth(position.month)
    }
    // Skip sequential neighbor preloading while shuffled slideshow jumps unpredictably across the library.
    if (!(isSlideshowActive && slideshowPreferences.shuffle)) {
        val preloadUrlForAsset: (TimelineAsset) -> String? = remember(effectivePhotoUrl, previewUrl) {
            { candidate -> if (candidate.isImage) effectivePhotoUrl(candidate.id) else previewUrl(candidate.id) }
        }
        PreloadNeighbours(layout, position, viewerSize, imageLoader, preloadUrlForAsset, onLoadMonth)
    }

    var imageFailed by remember(displayAsset?.id) { mutableStateOf(false) }
    var fallbackToPreview by remember(displayAsset?.id, useFullsize) { mutableStateOf(false) }
    var imageReloadKey by remember(displayAsset?.id) { mutableIntStateOf(0) }
    // Videos always use preview thumbnails as posters; still photos use fullsize when enabled (with preview fallback).
    val activeImageUrl = displayAsset?.let { target ->
        if (target.isImage && useFullsize && !fallbackToPreview) effectivePhotoUrl(target.id) else previewUrl(target.id)
    }

    fun show(newPosition: AssetPosition, revealDetails: Boolean = !isSlideshowActive) {
        selectedStackAsset = null
        isStackStripOpen = false
        isPlayingLivePhoto = false
        requestedPosition = newPosition
        if (revealDetails) detailsShownAt++
    }

    fun startSlideshow() {
        if (layout.assetCount <= 1) return
        selectedStackAsset = null
        isStackStripOpen = false
        isInfoOpen = false
        isPlayingLivePhoto = false
        slideshowOrder.reset(layout.overallIndexOf(position))
        isSlideshowActive = true
        isSlideshowPaused = false
        detailsShownAt = 0
        showDetails = false
        slideTimerResetTick++
    }

    fun stopSlideshow() {
        isSlideshowActive = false
        isSlideshowPaused = false
        detailsShownAt++
    }

    fun stepSlideshow(forward: Boolean, manual: Boolean) {
        if (layout.assetCount <= 1) return
        val currentOverall = layout.overallIndexOf(position)
        val targetOverall = if (forward) {
            slideshowOrder.nextIndex(currentOverall, layout.assetCount, slideshowPreferences.shuffle)
        } else {
            slideshowOrder.previousIndex(currentOverall, layout.assetCount, slideshowPreferences.shuffle)
        } ?: return
        val targetPos = layout.positionAtOverallIndex(targetOverall) ?: return
        slideshowDirection++
        show(targetPos, revealDetails = manual && isSlideshowPaused)
        slideTimerResetTick++
    }

    // Automatic slide progression for photos (and timeout recovery if a shuffled month fails to load).
    val currentStepForward by rememberUpdatedState { stepSlideshow(forward = true, manual = false) }
    LaunchedEffect(
        isSlideshowActive,
        isSlideshowPaused,
        position,
        displayAsset?.id,
        isVideo,
        slideshowPreferences.intervalSeconds,
        slideTimerResetTick
    ) {
        if (!isSlideshowActive || isSlideshowPaused) return@LaunchedEffect
        if (displayAsset == null) {
            delay(SlideshowUnloadedTimeoutMillis)
            currentStepForward()
            return@LaunchedEffect
        }
        if (isVideo) return@LaunchedEffect
        delay(slideshowPreferences.intervalSeconds * 1000L)
        currentStepForward()
    }

    // Automatic slide progression when a video finishes (or errors) during Slideshow mode.
    // Gated on isCurrentMediaPrepared so a previous video's STATE_ENDED never skips the next video.
    LaunchedEffect(
        isSlideshowActive,
        isSlideshowPaused,
        isVideo,
        isCurrentMediaPrepared,
        playbackState,
        playerError
    ) {
        if (!isSlideshowActive || isSlideshowPaused || !isVideo || !isCurrentMediaPrepared) return@LaunchedEffect
        when {
            playbackState == Player.STATE_ENDED -> currentStepForward()
            playerError != null -> {
                delay(SlideshowVideoErrorAdvanceMillis)
                currentStepForward()
            }
        }
    }

    Dialog(
        onDismissRequest = { onDismiss(position) },
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)
    ) {
        NoWindowShadow()
        val focusRequester = remember { FocusRequester() }
        var controlsFocused by remember { mutableStateOf(false) }
        var hadControlsFocus by remember { mutableStateOf(false) }
        // Set by Down until the bottom controls (video, photo actions, or slideshow HUD) take focus.
        var focusControls by remember { mutableStateOf(false) }
        var lastSeekAt by remember { mutableLongStateOf(0L) }
        val hasPhotoActions = layout.assetCount > 1 || hasLivePhoto || (loadStack != null && stackId != null && stackCount > 1) || loadAssetInfo != null

        LaunchedEffect(Unit) { focusRequester.tryRequestFocus() }
        // Take focus back whenever overlays/controls close or unmount while focused so D-pad keys never go dead.
        LaunchedEffect(controlsFocused, showDetails, isInfoOpen, isStackStripOpen, focusControls) {
            if (controlsFocused) {
                hadControlsFocus = true
            } else if (hadControlsFocus && !isInfoOpen && !isStackStripOpen && !focusControls) {
                hadControlsFocus = false
                if (!focusRequester.tryRequestFocus()) {
                    withFrameNanos { }
                    if (!controlsFocused && !isInfoOpen && !isStackStripOpen && !focusControls) {
                        focusRequester.tryRequestFocus()
                    }
                }
            }
            if (!showDetails && !isInfoOpen && !isStackStripOpen) {
                focusControls = false
                hadControlsFocus = false
                focusRequester.tryRequestFocus()
            }
        }
        // Back hierarchy: Info drawer -> Stack strip -> Bottom controls -> Slideshow -> Dismiss viewer.
        BackHandler(enabled = isSlideshowActive && !controlsFocused) {
            stopSlideshow()
            focusRequester.tryRequestFocus()
        }
        BackHandler(enabled = controlsFocused) {
            showDetails = false
            focusRequester.tryRequestFocus()
        }
        BackHandler(enabled = isStackStripOpen) {
            isStackStripOpen = false
            focusRequester.tryRequestFocus()
        }
        BackHandler(enabled = isInfoOpen) {
            isInfoOpen = false
            focusRequester.tryRequestFocus()
        }

        KeepScreenOn(
            (isVideo && player != null && !showPlay) ||
                (isSlideshowActive && !isSlideshowPaused) ||
                isPlayingLivePhoto
        )

        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier
                .fillMaxSize()
                .background(Color.Black)
                .focusRequester(focusRequester)
                .onPreviewKeyEvent { event ->
                    // Keep controls up while navigating them, except when Back is dismissing them.
                    if ((controlsFocused || isStackStripOpen) &&
                        event.type == KeyEventType.KeyDown &&
                        event.key != Key.Back
                    ) {
                        detailsShownAt++
                    }
                    false
                }
                .onKeyEvent { event ->
                    if (event.type != KeyEventType.KeyDown) return@onKeyEvent false
                    if (isInfoOpen) {
                        if (event.key == Key.Info || event.key == Key.Menu || event.key == Key.DirectionLeft) {
                            isInfoOpen = false
                            focusRequester.tryRequestFocus()
                            return@onKeyEvent true
                        }
                        return@onKeyEvent false
                    }
                    if (isStackStripOpen) {
                        if (event.key == Key.DirectionUp) {
                            isStackStripOpen = false
                            focusRequester.tryRequestFocus()
                            return@onKeyEvent true
                        }
                        return@onKeyEvent false
                    }
                    val action = viewerActionFor(
                        key = event.key,
                        isVideo = isVideo,
                        controlsFocused = controlsFocused,
                        isSlideshowActive = isSlideshowActive
                    ) ?: return@onKeyEvent false
                    when (action) {
                        ViewerAction.Previous -> if (isSlideshowActive) {
                            focusControls = false
                            stepSlideshow(forward = false, manual = true)
                        } else {
                            previous?.let {
                                focusControls = false
                                show(it)
                            }
                        }
                        ViewerAction.Next -> if (isSlideshowActive) {
                            focusControls = false
                            stepSlideshow(forward = true, manual = true)
                        } else {
                            next?.let {
                                focusControls = false
                                show(it)
                            }
                        }
                        ViewerAction.ToggleDetails -> if (!isVideo && imageFailed && event.key.isConfirmKey()) {
                            imageFailed = false
                            fallbackToPreview = false
                            imageReloadKey++
                        } else if (showDetails) {
                            showDetails = false
                        } else {
                            detailsShownAt++
                        }
                        ViewerAction.ToggleInfo -> if (displayAsset != null && loadAssetInfo != null) {
                            isStackStripOpen = false
                            isInfoOpen = !isInfoOpen
                            if (!isInfoOpen) focusRequester.tryRequestFocus()
                        }
                        ViewerAction.SeekBack, ViewerAction.SeekForward -> {
                            val active = player
                            val keyEvent = event.nativeKeyEvent
                            // Holding the key skips at a steady pace rather than at the key repeat rate.
                            if (active != null && (keyEvent.repeatCount == 0 || keyEvent.eventTime - lastSeekAt >= SeekRepeatMillis)) {
                                lastSeekAt = keyEvent.eventTime
                                if (action == ViewerAction.SeekBack) active.seekBack() else active.seekForward()
                            }
                            detailsShownAt++
                        }
                        ViewerAction.PlayPause -> if (isSlideshowActive) {
                            isSlideshowPaused = !isSlideshowPaused
                            if (isSlideshowPaused) {
                                detailsShownAt++
                            } else {
                                detailsShownAt = 0
                                showDetails = false
                            }
                        } else {
                            pendingAutoPlayUri = null
                            playPause?.onClick()
                            detailsShownAt++
                        }
                        ViewerAction.Play -> if (isSlideshowActive) {
                            isSlideshowPaused = false
                            detailsShownAt = 0
                            showDetails = false
                        } else {
                            pendingAutoPlayUri = null
                            player?.let { Util.handlePlayButtonAction(it) }
                            detailsShownAt++
                        }
                        ViewerAction.Pause -> if (isSlideshowActive) {
                            isSlideshowPaused = true
                            detailsShownAt++
                        } else {
                            pendingAutoPlayUri = null
                            player?.let { Util.handlePauseButtonAction(it) }
                            detailsShownAt++
                        }
                        ViewerAction.FocusControls -> {
                            if (isVideo || isSlideshowActive || hasPhotoActions) {
                                focusControls = true
                            }
                            detailsShownAt++
                        }
                        ViewerAction.LeaveControls -> {
                            focusControls = false
                            focusRequester.tryRequestFocus()
                        }
                    }
                    true
                }
                .focusable()
        ) {
            when {
                displayAsset == null -> CircularProgressIndicator()
                isVideo || (isPlayingLivePhoto && player != null) -> {
                    val active = player
                    if (active != null) {
                        VideoSurface(
                            player = active,
                            showBuffering = isVideo,
                            showError = isVideo,
                            onSurfaceReady = {
                                if (pendingAutoPlayUri != null &&
                                    pendingAutoPlayUri == activeVideoUri &&
                                    !slideshowPausedNow
                                ) {
                                    pendingAutoPlayUri = null
                                    active.play()
                                }
                            }
                        ) {
                            ViewerImage(
                                asset = displayAsset,
                                thumbnailUrl = thumbnailUrl(displayAsset.id),
                                previewUrl = activeImageUrl,
                                fallbackPreviewCacheKey = previewUrl(displayAsset.id),
                                viewerSize = viewerSize,
                                imageLoader = imageLoader
                            )
                        }
                    } else {
                        ViewerImage(
                            asset = displayAsset,
                            thumbnailUrl = thumbnailUrl(displayAsset.id),
                            previewUrl = activeImageUrl,
                            fallbackPreviewCacheKey = previewUrl(displayAsset.id),
                            viewerSize = viewerSize,
                            imageLoader = imageLoader
                        )
                    }
                }
                isSlideshowActive -> {
                    Crossfade(
                        targetState = displayAsset,
                        animationSpec = tween(SlideshowCrossfadeMillis),
                        label = "slideshow_crossfade",
                        modifier = Modifier
                            .fillMaxSize()
                            .clipToBounds()
                    ) { slideAsset ->
                        var slideFallback by remember(slideAsset.id, useFullsize) { mutableStateOf(false) }
                        val slideImageUrl = if (useFullsize && !slideFallback) {
                            effectivePhotoUrl(slideAsset.id)
                        } else {
                            previewUrl(slideAsset.id)
                        }
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .kenBurnsMotion(
                                    slideKey = slideAsset.id,
                                    enabled = slideshowPreferences.kenBurns,
                                    paused = isSlideshowPaused,
                                    durationMillis = slideshowPreferences.intervalSeconds * 1000,
                                    directionSeed = slideshowDirection
                                )
                        ) {
                            ViewerImage(
                                asset = slideAsset,
                                thumbnailUrl = thumbnailUrl(slideAsset.id),
                                previewUrl = slideImageUrl,
                                fallbackPreviewCacheKey = previewUrl(slideAsset.id),
                                viewerSize = viewerSize,
                                imageLoader = imageLoader,
                                onError = {
                                    // Silently fall back to preview if fullsize fails during slideshow.
                                    if (useFullsize && !slideFallback) slideFallback = true
                                }
                            )
                        }
                    }
                }
                else -> {
                    ViewerImage(
                        asset = displayAsset,
                        thumbnailUrl = thumbnailUrl(displayAsset.id),
                        previewUrl = activeImageUrl,
                        fallbackPreviewCacheKey = previewUrl(displayAsset.id),
                        viewerSize = viewerSize,
                        imageLoader = imageLoader,
                        reloadKey = imageReloadKey,
                        onError = {
                            if (useFullsize && !fallbackToPreview) {
                                fallbackToPreview = true
                            } else {
                                imageFailed = true
                            }
                        },
                        onSuccess = { imageFailed = false }
                    )
                    if (imageFailed) {
                        MediaErrorCard(
                            title = stringResource(R.string.photo_error_title),
                            message = stringResource(R.string.photo_error_message),
                            hint = stringResource(R.string.video_retry_hint)
                        )
                    }
                }
            }

            // Subtle top-left LIVE pill while a Live Photo clip is playing or when details are shown.
            AnimatedVisibility(
                visible = hasLivePhoto && !isSlideshowActive && (isPlayingLivePhoto || showDetails),
                enter = fadeIn(),
                exit = fadeOut(),
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .padding(32.dp)
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    modifier = Modifier
                        .background(
                            if (isPlayingLivePhoto) Color.White.copy(alpha = 0.9f) else Color.Black.copy(alpha = 0.55f),
                            RoundedCornerShape(16.dp)
                        )
                        .padding(horizontal = 12.dp, vertical = 6.dp)
                ) {
                    val badgeColor = if (isPlayingLivePhoto) Color.Black else Color.White
                    Icon(
                        painter = painterResource(R.drawable.ic_motion_photos_on),
                        contentDescription = null,
                        tint = badgeColor,
                        modifier = Modifier.size(16.dp)
                    )
                    Text(
                        text = stringResource(R.string.live_photo_badge),
                        style = MaterialTheme.typography.labelMedium,
                        color = badgeColor
                    )
                }
            }

            // Ambient slideshow clock & caption overlay while HUD is hidden.
            AnimatedVisibility(
                visible = isSlideshowActive && !showDetails && displayAsset != null &&
                    (slideshowPreferences.showClock || slideshowPreferences.showCaption),
                enter = fadeIn(),
                exit = fadeOut(),
                modifier = Modifier
                    .align(Alignment.BottomStart)
                    .fillMaxWidth()
            ) {
                if (displayAsset != null) {
                    SlideshowAmbientOverlay(
                        asset = displayAsset,
                        formats = formats,
                        showClock = slideshowPreferences.showClock,
                        showCaption = slideshowPreferences.showCaption
                    )
                }
            }

            // Main bottom details + controls bar (photos, videos, stack strip, or slideshow HUD).
            AnimatedVisibility(
                visible = showDetails && displayAsset != null && !isInfoOpen,
                enter = fadeIn(),
                exit = fadeOut(),
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
            ) {
                if (displayAsset != null) {
                    AssetDetails(
                        asset = displayAsset,
                        formats = formats,
                        overallIndex = layout.overallIndexOf(position),
                        total = layout.assetCount,
                        statusBanner = if (isSlideshowActive && isSlideshowPaused) {
                            stringResource(R.string.slideshow_paused)
                        } else {
                            null
                        }
                    ) {
                        if (isStackStripOpen && stackId != null && !isSlideshowActive) {
                            StackStrip(
                                expectedStackId = stackId,
                                state = stackLoadState,
                                selectedAssetId = displayAsset.id,
                                thumbnailUrl = thumbnailUrl,
                                imageLoader = imageLoader,
                                onSelectAsset = { picked -> selectedStackAsset = picked },
                                onRetry = {
                                    focusRequester.tryRequestFocus()
                                    stackRetryTick++
                                },
                                onClose = {
                                    isStackStripOpen = false
                                    focusRequester.tryRequestFocus()
                                },
                                modifier = Modifier.padding(top = 18.dp)
                            )
                        }
                        when {
                            isSlideshowActive -> {
                                SlideshowControlsBar(
                                    isPaused = isSlideshowPaused,
                                    shuffle = slideshowPreferences.shuffle,
                                    intervalSeconds = slideshowPreferences.intervalSeconds,
                                    requestFocus = focusControls,
                                    onFocusRequested = { focusControls = false },
                                    onPrevious = {
                                        focusControls = false
                                        stepSlideshow(forward = false, manual = true)
                                    },
                                    onTogglePause = {
                                        isSlideshowPaused = !isSlideshowPaused
                                        detailsShownAt++
                                    },
                                    onNext = {
                                        focusControls = false
                                        stepSlideshow(forward = true, manual = true)
                                    },
                                    onToggleShuffle = {
                                        val nextShuffle = !slideshowPreferences.shuffle
                                        onUpdateSlideshowPreferences?.invoke { it.copy(shuffle = nextShuffle) }
                                        slideshowOrder.reset(layout.overallIndexOf(position))
                                        detailsShownAt++
                                    },
                                    onCycleInterval = {
                                        val intervals = SlideshowPreferences.SupportedIntervals
                                        val currentIdx = intervals.indexOf(slideshowPreferences.intervalSeconds)
                                        val nextInterval = intervals[(currentIdx + 1) % intervals.size]
                                        onUpdateSlideshowPreferences?.invoke { it.copy(intervalSeconds = nextInterval) }
                                        slideTimerResetTick++
                                        detailsShownAt++
                                    },
                                    onStop = {
                                        stopSlideshow()
                                        focusRequester.tryRequestFocus()
                                    },
                                    modifier = Modifier
                                        .padding(top = 20.dp)
                                        .onFocusChanged { controlsFocused = it.hasFocus }
                                )
                                DisposableEffect(Unit) { onDispose { controlsFocused = false } }
                            }
                            isVideo && player != null -> {
                                VideoControls(
                                    player = player!!,
                                    knownDuration = displayAsset.duration,
                                    hasPrevious = previous != null,
                                    hasNext = next != null,
                                    onPrevious = {
                                        focusControls = false
                                        previous?.let { show(it) }
                                    },
                                    onNext = {
                                        focusControls = false
                                        next?.let { show(it) }
                                    },
                                    requestFocus = focusControls,
                                    onFocusRequested = { focusControls = false },
                                    onStartSlideshow = if (layout.assetCount > 1) {
                                        {
                                            focusControls = false
                                            startSlideshow()
                                        }
                                    } else {
                                        null
                                    },
                                    onToggleStack = if (loadStack != null && stackId != null && stackCount > 1) {
                                        {
                                            isStackStripOpen = !isStackStripOpen
                                            detailsShownAt++
                                        }
                                    } else {
                                        null
                                    },
                                    onOpenDetails = if (loadAssetInfo != null) {
                                        {
                                            focusControls = false
                                            isStackStripOpen = false
                                            isInfoOpen = true
                                        }
                                    } else {
                                        null
                                    },
                                    modifier = Modifier
                                        .padding(top = 24.dp)
                                        .onFocusChanged { controlsFocused = it.hasFocus }
                                )
                                // Removing the focused controls doesn't always report the focus leaving.
                                DisposableEffect(Unit) { onDispose { controlsFocused = false } }
                            }
                            !isVideo -> {
                                PhotoActionBar(
                                    canStartSlideshow = layout.assetCount > 1,
                                    hasLivePhoto = hasLivePhoto,
                                    isPlayingLivePhoto = isPlayingLivePhoto,
                                    stackCount = if (loadStack != null && stackId != null) stackCount else 0,
                                    isStackOpen = isStackStripOpen,
                                    hasDetails = loadAssetInfo != null,
                                    requestFocus = focusControls,
                                    onFocusRequested = { focusControls = false },
                                    onStartSlideshow = {
                                        focusControls = false
                                        startSlideshow()
                                    },
                                    onToggleLivePhoto = {
                                        isPlayingLivePhoto = !isPlayingLivePhoto
                                        detailsShownAt++
                                    },
                                    onToggleStack = {
                                        isStackStripOpen = !isStackStripOpen
                                        detailsShownAt++
                                    },
                                    onOpenDetails = {
                                        focusControls = false
                                        isStackStripOpen = false
                                        isInfoOpen = true
                                    },
                                    modifier = Modifier
                                        .padding(top = 20.dp)
                                        .onFocusChanged { controlsFocused = it.hasFocus }
                                )
                                DisposableEffect(Unit) { onDispose { controlsFocused = false } }
                            }
                        }
                    }
                }
            }

            // Right-side EXIF & metadata drawer.
            AnimatedVisibility(
                visible = isInfoOpen && displayAsset != null,
                enter = slideInHorizontally(initialOffsetX = { it }) + fadeIn(),
                exit = slideOutHorizontally(targetOffsetX = { it }) + fadeOut(),
                modifier = Modifier
                    .align(Alignment.CenterEnd)
                    .fillMaxHeight()
            ) {
                if (displayAsset != null) {
                    AssetInfoDrawer(
                        asset = displayAsset,
                        detailState = detailState,
                        formats = formats,
                        requestedQuality = viewerPreferences.photoQuality,
                        usedFallbackPreview = fallbackToPreview,
                        onRetry = { detailRetryTick++ },
                        onClose = {
                            isInfoOpen = false
                            focusRequester.tryRequestFocus()
                        }
                    )
                }
            }
        }
    }
}

@Composable
private fun Modifier.kenBurnsMotion(
    slideKey: String,
    enabled: Boolean,
    paused: Boolean,
    durationMillis: Int,
    directionSeed: Int
): Modifier {
    if (!enabled) return this
    val progress = remember(slideKey) { Animatable(0f) }
    // Freeze pan direction per slide so outgoing crossfade frames never snap direction.
    val frozenSeed = remember(slideKey) { directionSeed }
    LaunchedEffect(slideKey, paused, durationMillis) {
        if (paused) return@LaunchedEffect
        val remainingFraction = (1f - progress.value).coerceIn(0f, 1f)
        val remainingMs = (durationMillis * remainingFraction).toInt().coerceAtLeast(300)
        progress.animateTo(
            targetValue = 1f,
            animationSpec = tween(durationMillis = remainingMs, easing = LinearEasing)
        )
    }
    val panSignX = if (frozenSeed % 2 == 0) 1f else -1f
    val panSignY = if ((frozenSeed / 2) % 2 == 0) 1f else -1f
    return this.graphicsLayer {
        val t = progress.value
        val scale = 1f + 0.07f * t
        scaleX = scale
        scaleY = scale
        translationX = size.width * 0.015f * t * panSignX
        translationY = size.height * 0.012f * t * panSignY
    }
}

@Composable
internal fun AmbientClockText(
    modifier: Modifier = Modifier,
    style: androidx.compose.ui.text.TextStyle = MaterialTheme.typography.displaySmall,
    color: Color = Color.White
) {
    val context = LocalContext.current
    val timeFormat = remember(context) { DateFormat.getTimeFormat(context) }
    var currentTime by remember(timeFormat) { mutableStateOf(timeFormat.format(Date())) }
    LaunchedEffect(timeFormat) {
        while (true) {
            currentTime = timeFormat.format(Date())
            val now = System.currentTimeMillis()
            val delayMs = (60_000L - (now % 60_000L)).coerceAtLeast(1_000L)
            delay(delayMs)
        }
    }
    Text(
        text = currentTime,
        style = style.copy(fontFeatureSettings = "tnum"),
        color = color,
        modifier = modifier
    )
}

@Composable
private fun SlideshowAmbientOverlay(
    asset: TimelineAsset,
    formats: TimelineDateFormats,
    showClock: Boolean,
    showCaption: Boolean
) {
    val place = listOfNotNull(asset.city, asset.country).joinToString(", ")
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(DetailsScrim)
            .padding(horizontal = 48.dp, vertical = 32.dp)
    ) {
        if (showClock) {
            AmbientClockText(
                style = MaterialTheme.typography.displaySmall,
                color = Color.White.copy(alpha = 0.92f)
            )
        }
        if (showCaption) {
            val caption = listOfNotNull(
                formats.fullDate(asset.takenAt),
                place.takeIf { it.isNotEmpty() }
            ).joinToString(" · ")
            Text(
                text = caption,
                style = MaterialTheme.typography.titleMedium,
                color = Color.White.copy(alpha = 0.82f)
            )
        }
    }
}

private fun <K, V> putBounded(map: LinkedHashMap<K, V>, key: K, value: V, maxSize: Int) {
    map[key] = value
    if (map.size > maxSize) {
        val oldest = map.entries.iterator().next().key
        map.remove(oldest)
    }
}

/**
 * Removes the dialog window's shadow, which the full-screen viewer never shows. Android draws a
 * window with a shadow into a larger buffer and has the display hardware crop the margin off.
 * Some TVs (e.g. a Realtek-based Sanyo on Android 9) sometimes skip that crop while a video is on
 * screen, drawing the whole viewer shifted down and to the right.
 */
@Composable
private fun NoWindowShadow() {
    val window = (LocalView.current.parent as? DialogWindowProvider)?.window
    LaunchedEffect(window) { window?.setElevation(0f) }
}

/** Stops the screen saver from starting while [enabled], e.g. while a video or slideshow plays. */
@Composable
private fun KeepScreenOn(enabled: Boolean) {
    val view = LocalView.current
    DisposableEffect(view, enabled) {
        view.keepScreenOn = enabled
        onDispose { view.keepScreenOn = false }
    }
}

@Composable
private fun ViewerImage(
    asset: TimelineAsset,
    thumbnailUrl: String?,
    previewUrl: String?,
    viewerSize: CoilSize,
    imageLoader: ImageLoader,
    fallbackPreviewCacheKey: String? = null,
    reloadKey: Int = 0,
    onError: (() -> Unit)? = null,
    onSuccess: (() -> Unit)? = null
) {
    val context = LocalPlatformContext.current
    val bestPlaceholderKey = remember(previewUrl, fallbackPreviewCacheKey, thumbnailUrl, reloadKey, imageLoader) {
        val cache = imageLoader.memoryCache
        when {
            fallbackPreviewCacheKey != null &&
                fallbackPreviewCacheKey != previewUrl &&
                cache?.get(MemoryCache.Key(fallbackPreviewCacheKey)) != null -> fallbackPreviewCacheKey
            thumbnailUrl != null -> thumbnailUrl
            else -> null
        }
    }
    val hasCachedPreviewOrThumb = remember(previewUrl, bestPlaceholderKey, reloadKey, imageLoader) {
        val cache = imageLoader.memoryCache
        (previewUrl != null && cache?.get(MemoryCache.Key(previewUrl)) != null) ||
            (bestPlaceholderKey != null && cache?.get(MemoryCache.Key(bestPlaceholderKey)) != null)
    }
    val cachedThumbHash = remember(asset.thumbhash, hasCachedPreviewOrThumb) {
        if (hasCachedPreviewOrThumb) null else cachedThumbHashBitmap(asset.thumbhash)
    }
    val asyncThumbHash = if (hasCachedPreviewOrThumb || cachedThumbHash != null) {
        null
    } else {
        rememberThumbHashPlaceholder(asset.thumbhash)
    }
    val request = remember(asset.id, previewUrl, bestPlaceholderKey, viewerSize, cachedThumbHash, context) {
        buildViewerPreviewRequest(
            context = context,
            previewUrl = previewUrl,
            viewerSize = viewerSize,
            thumbnailUrl = bestPlaceholderKey,
            cachedThumbHash = cachedThumbHash
        )
    }
    key(asset.id, previewUrl, reloadKey) {
        AsyncImage(
            model = request,
            imageLoader = imageLoader,
            placeholder = if (hasCachedPreviewOrThumb || cachedThumbHash != null) null else asyncThumbHash?.painter,
            contentDescription = null,
            contentScale = ContentScale.Fit,
            onError = onError?.let { callback -> { callback() } },
            onSuccess = if (onSuccess != null || asyncThumbHash != null) {
                {
                    asyncThumbHash?.cancel()
                    onSuccess?.invoke()
                }
            } else {
                null
            },
            modifier = Modifier.fillMaxSize()
        )
    }
}

internal fun buildViewerPreviewRequest(
    context: PlatformContext,
    previewUrl: String?,
    viewerSize: CoilSize,
    thumbnailUrl: String? = null,
    cachedThumbHash: Bitmap? = null
): ImageRequest = ImageRequest.Builder(context)
    .data(previewUrl)
    .memoryCacheKey(previewUrl)
    .size(viewerSize)
    .scale(Scale.FIT)
    .precision(Precision.INEXACT)
    .crossfade(false)
    // Override the ImageLoader's grid RGB_565 default so full-screen TV photos avoid color banding.
    .allowRgb565(false)
    .apply {
        // Show the grid's thumbnail, or an already-decoded placeholder, until the preview arrives.
        if (thumbnailUrl != null) placeholderMemoryCacheKey(thumbnailUrl)
        if (cachedThumbHash != null) placeholder(cachedThumbHash.asImage())
    }
    .build()

private fun Key.isConfirmKey() = this == Key.DirectionCenter || this == Key.Enter || this == Key.NumPadEnter

/** Starts fetching nearby previews at the exact viewer size and scale so stepping is instant. */
@Composable
private fun PreloadNeighbours(
    layout: TimelineLayout,
    position: AssetPosition,
    viewerSize: CoilSize,
    imageLoader: ImageLoader,
    urlForAsset: (TimelineAsset) -> String?,
    onLoadMonth: (month: Int) -> Unit
) {
    val context = LocalPlatformContext.current
    val next = layout.positionAfter(position)
    val nextTwo = next?.let(layout::positionAfter)
    val previous = layout.positionBefore(position)
    val currentUrl = layout.assetAt(position)?.let(urlForAsset)
    val neighbours = listOfNotNull(next, previous, nextTwo)
    // Include each position so stepping between two unloaded months still triggers onLoadMonth.
    val neighbourKeys = neighbours.map { it to layout.assetAt(it)?.id }
    val inFlight = remember(imageLoader) { HashMap<String, Disposable>() }
    DisposableEffect(imageLoader) {
        onDispose {
            for (disposable in inFlight.values) disposable.dispose()
            inFlight.clear()
        }
    }
    LaunchedEffect(neighbourKeys, currentUrl, viewerSize, imageLoader) {
        val desired = HashSet<String>(neighbours.size)
        val cache = imageLoader.memoryCache
        for (neighbour in neighbours) {
            val asset = layout.assetAt(neighbour)
            if (asset == null) {
                onLoadMonth(neighbour.month)
            } else {
                val url = urlForAsset(asset) ?: continue
                if (cache?.get(MemoryCache.Key(url)) == null) desired.add(url)
            }
        }
        val iter = inFlight.entries.iterator()
        while (iter.hasNext()) {
            val entry = iter.next()
            // Don't abort an in-flight preload for the photo the user just stepped onto.
            if (entry.value.isDisposed || (entry.key !in desired && entry.key != currentUrl)) {
                entry.value.dispose()
                iter.remove()
            }
        }
        for (url in desired) {
            if (url in inFlight) continue
            inFlight[url] = imageLoader.enqueue(buildViewerPreviewRequest(context, url, viewerSize))
        }
    }
}

/** The date, place and position of [asset], above anything in [content], e.g. video or photo controls. */
@Composable
private fun AssetDetails(
    asset: TimelineAsset,
    formats: TimelineDateFormats,
    overallIndex: Int,
    total: Int,
    statusBanner: String? = null,
    content: @Composable () -> Unit = {}
) {
    val locale = LocalConfiguration.current.locales[0]
    val numberFormat = remember(locale) { NumberFormat.getIntegerInstance(locale) }
    val place = listOfNotNull(asset.city, asset.country).joinToString(", ")

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(DetailsScrim)
            .padding(horizontal = 48.dp, vertical = 32.dp)
    ) {
        Row(verticalAlignment = Alignment.Bottom) {
            Column(modifier = Modifier.weight(1f)) {
                if (statusBanner != null) {
                    Text(
                        text = statusBanner,
                        style = MaterialTheme.typography.labelLarge,
                        color = Color.White.copy(alpha = 0.85f),
                        modifier = Modifier.padding(bottom = 4.dp)
                    )
                }
                Text(
                    text = formats.fullDate(asset.takenAt),
                    style = MaterialTheme.typography.titleLarge,
                    color = Color.White
                )
                Text(
                    text = if (place.isEmpty()) formats.time(asset.takenAt) else "${formats.time(asset.takenAt)} · $place",
                    style = MaterialTheme.typography.bodyLarge,
                    color = Color.White.copy(alpha = 0.8f)
                )
            }
            Text(
                text = stringResource(
                    R.string.viewer_position,
                    numberFormat.format(overallIndex + 1),
                    numberFormat.format(total)
                ),
                style = MaterialTheme.typography.bodyMedium,
                color = Color.White.copy(alpha = 0.8f)
            )
        }
        content()
    }
}

private val DetailsScrim = Brush.verticalGradient(listOf(Color.Transparent, Color.Black.copy(alpha = 0.78f)))
private const val DetailsVisibleMillis = 4000L
private const val SeekRepeatMillis = 250L
private const val VideoSurfaceReadyFallbackMillis = 300L
private const val LivePhotoAutoPlayDelayMillis = 350L
private const val SlideshowCrossfadeMillis = 700
private const val SlideshowUnloadedTimeoutMillis = 12_000L
private const val SlideshowVideoErrorAdvanceMillis = 3_000L
private const val MaxSessionCacheEntries = 64
