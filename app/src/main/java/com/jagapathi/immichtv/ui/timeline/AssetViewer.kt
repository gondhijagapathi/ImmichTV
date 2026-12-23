package com.jagapathi.immichtv.ui.timeline

import androidx.activity.compose.BackHandler
import androidx.annotation.OptIn
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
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
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.LocalWindowInfo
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
import androidx.media3.ui.compose.state.rememberPlayPauseButtonState
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import android.graphics.Bitmap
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
import com.jagapathi.immichtv.ui.components.tryRequestFocus
import kotlinx.coroutines.delay
import java.text.NumberFormat

/**
 * Shows one asset at a time over the whole screen, playing videos. Back closes it, reporting where
 * the viewer ended up so the grid can focus that photo. See [viewerActionFor] for what each key does.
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
    onPositionChanged: ((AssetPosition) -> Unit)? = null
) {
    val context = LocalPlatformContext.current
    val imageLoader = remember(context) { SingletonImageLoader.get(context) }
    val windowSize = LocalWindowInfo.current.containerSize
    val viewerSize = remember(windowSize) {
        CoilSize(windowSize.width.coerceAtLeast(1), windowSize.height.coerceAtLeast(1))
    }
    var requestedPosition by remember { mutableStateOf(startPosition) }
    // The month may turn out smaller than the server's count once it loads.
    val position = layout.coerce(requestedPosition)
    val asset = layout.assetAt(position)
    val isVideo = asset?.isImage == false
    val previous = layout.positionBefore(position)
    val next = layout.positionAfter(position)

    // Created lazily on the first video, so photo-only browsing doesn't spin up ExoPlayer.
    var player by remember { mutableStateOf<Player?>(null) }
    DisposableEffect(player) {
        val current = player
        onDispose { current?.release() }
    }
    val videoUri = if (isVideo) videoUrl(asset.id) else null
    LaunchedEffect(videoUri) {
        if (videoUri == null) {
            player?.stop()
            player?.clearMediaItems()
        } else {
            val active = player ?: createPlayer().also { player = it }
            active.setMediaItem(MediaItem.fromUri(videoUri))
            active.prepare()
            active.play()
        }
    }
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) { player?.pause() }
    val playPause = player?.let { rememberPlayPauseButtonState(it) }
    val showPlay = playPause?.showPlay ?: false

    // Bumped to show the details again and restart the timer that hides them.
    var detailsShownAt by remember { mutableIntStateOf(0) }
    var showDetails by remember { mutableStateOf(true) }
    // A video that's paused, finished or failed keeps its controls on screen.
    val keepDetails = isVideo && showPlay
    LaunchedEffect(detailsShownAt, keepDetails) {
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
    LaunchedEffect(position.month, asset == null) {
        if (asset == null) onLoadMonth(position.month)
    }
    PreloadNeighbours(layout, position, viewerSize, imageLoader, previewUrl, onLoadMonth)

    var imageFailed by remember(asset?.id) { mutableStateOf(false) }
    var imageReloadKey by remember(asset?.id) { mutableIntStateOf(0) }

    fun show(newPosition: AssetPosition) {
        requestedPosition = newPosition
        detailsShownAt++
    }

    Dialog(
        onDismissRequest = { onDismiss(position) },
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)
    ) {
        NoWindowShadow()
        val focusRequester = remember { FocusRequester() }
        var controlsFocused by remember { mutableStateOf(false) }
        // Set by down on a video until the controls have taken focus.
        var focusControls by remember { mutableStateOf(false) }
        var lastSeekAt by remember { mutableLongStateOf(0L) }

        LaunchedEffect(Unit) { focusRequester.tryRequestFocus() }
        // Take focus back when the video controls go away, so the keys keep working, and drop
        // any unconsumed request to focus controls so it doesn't fire on a later video.
        LaunchedEffect(isVideo, showDetails) {
            if (!isVideo || !showDetails) {
                focusControls = false
                focusRequester.tryRequestFocus()
            }
        }
        BackHandler(enabled = controlsFocused) { showDetails = false }
        KeepScreenOn(isVideo && player != null && !showPlay)

        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier
                .fillMaxSize()
                .background(Color.Black)
                .focusRequester(focusRequester)
                .onPreviewKeyEvent { event ->
                    // Keep the controls up while they're being used, but not when back is hiding them.
                    if (controlsFocused && event.type == KeyEventType.KeyDown && event.key != Key.Back) {
                        detailsShownAt++
                    }
                    false
                }
                .onKeyEvent { event ->
                    if (event.type != KeyEventType.KeyDown) return@onKeyEvent false
                    val action = viewerActionFor(event.key, isVideo, controlsFocused) ?: return@onKeyEvent false
                    when (action) {
                        ViewerAction.Previous -> previous?.let {
                            focusControls = false
                            show(it)
                        }
                        ViewerAction.Next -> next?.let {
                            focusControls = false
                            show(it)
                        }
                        ViewerAction.ToggleDetails -> if (!isVideo && imageFailed && event.key.isConfirmKey()) {
                            imageFailed = false
                            imageReloadKey++
                        } else if (showDetails) {
                            showDetails = false
                        } else {
                            detailsShownAt++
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
                        ViewerAction.PlayPause -> {
                            playPause?.onClick()
                            detailsShownAt++
                        }
                        ViewerAction.Play -> {
                            player?.let { Util.handlePlayButtonAction(it) }
                            detailsShownAt++
                        }
                        ViewerAction.Pause -> {
                            player?.let { Util.handlePauseButtonAction(it) }
                            detailsShownAt++
                        }
                        ViewerAction.FocusControls -> {
                            focusControls = true
                            detailsShownAt++
                        }
                        ViewerAction.LeaveControls -> { focusRequester.tryRequestFocus() }
                    }
                    true
                }
                .focusable()
        ) {
            when {
                asset == null -> CircularProgressIndicator()
                asset.isImage -> {
                    ViewerImage(
                        asset = asset,
                        thumbnailUrl = thumbnailUrl(asset.id),
                        previewUrl = previewUrl(asset.id),
                        viewerSize = viewerSize,
                        imageLoader = imageLoader,
                        reloadKey = imageReloadKey,
                        onError = { imageFailed = true },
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
                else -> {
                    val active = player
                    if (active != null) {
                        VideoSurface(active) {
                            ViewerImage(asset, thumbnailUrl(asset.id), previewUrl(asset.id), viewerSize, imageLoader)
                        }
                    } else {
                        ViewerImage(asset, thumbnailUrl(asset.id), previewUrl(asset.id), viewerSize, imageLoader)
                    }
                }
            }

            AnimatedVisibility(
                visible = showDetails && asset != null,
                enter = fadeIn(),
                exit = fadeOut(),
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
            ) {
                if (asset != null) {
                    AssetDetails(
                        asset = asset,
                        formats = formats,
                        overallIndex = layout.overallIndexOf(position),
                        total = layout.assetCount
                    ) {
                        val active = player
                        if (!asset.isImage && active != null) {
                            VideoControls(
                                player = active,
                                knownDuration = asset.duration,
                                hasPrevious = previous != null,
                                hasNext = next != null,
                                onPrevious = {
                                    focusControls = false
                                    previous?.let(::show)
                                },
                                onNext = {
                                    focusControls = false
                                    next?.let(::show)
                                },
                                requestFocus = focusControls,
                                onFocusRequested = { focusControls = false },
                                modifier = Modifier
                                    .padding(top = 24.dp)
                                    .onFocusChanged { controlsFocused = it.hasFocus }
                            )
                            // Removing the focused controls doesn't always report the focus leaving.
                            DisposableEffect(Unit) { onDispose { controlsFocused = false } }
                        }
                    }
                }
            }
        }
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

/** Stops the screen saver from starting while [enabled], e.g. while a video plays. */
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
    reloadKey: Int = 0,
    onError: (() -> Unit)? = null,
    onSuccess: (() -> Unit)? = null
) {
    val context = LocalPlatformContext.current
    val hasCachedPreviewOrThumb = remember(previewUrl, thumbnailUrl, reloadKey, imageLoader) {
        val cache = imageLoader.memoryCache
        (previewUrl != null && cache?.get(MemoryCache.Key(previewUrl)) != null) ||
            (thumbnailUrl != null && cache?.get(MemoryCache.Key(thumbnailUrl)) != null)
    }
    val cachedThumbHash = remember(asset.thumbhash, hasCachedPreviewOrThumb) {
        if (hasCachedPreviewOrThumb) null else cachedThumbHashBitmap(asset.thumbhash)
    }
    val asyncThumbHash = if (hasCachedPreviewOrThumb || cachedThumbHash != null) {
        null
    } else {
        rememberThumbHashPlaceholder(asset.thumbhash)
    }
    val request = remember(asset.id, previewUrl, thumbnailUrl, viewerSize, cachedThumbHash, context) {
        buildViewerPreviewRequest(
            context = context,
            previewUrl = previewUrl,
            viewerSize = viewerSize,
            thumbnailUrl = thumbnailUrl,
            cachedThumbHash = cachedThumbHash
        )
    }
    key(asset.id, reloadKey) {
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
    previewUrl: (assetId: String) -> String?,
    onLoadMonth: (month: Int) -> Unit
) {
    val context = LocalPlatformContext.current
    val next = layout.positionAfter(position)
    val nextTwo = next?.let(layout::positionAfter)
    val previous = layout.positionBefore(position)
    val currentUrl = layout.assetAt(position)?.let { previewUrl(it.id) }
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
                val url = previewUrl(asset.id) ?: continue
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

/** The date, place and position of [asset], above anything in [content], e.g. video controls. */
@Composable
private fun AssetDetails(
    asset: TimelineAsset,
    formats: TimelineDateFormats,
    overallIndex: Int,
    total: Int,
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

private val DetailsScrim = Brush.verticalGradient(listOf(Color.Transparent, Color.Black.copy(alpha = 0.75f)))
private const val DetailsVisibleMillis = 4000L
private const val SeekRepeatMillis = 250L
