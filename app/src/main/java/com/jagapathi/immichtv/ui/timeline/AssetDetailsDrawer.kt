package com.jagapathi.immichtv.ui.timeline

import androidx.annotation.DrawableRes
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.focusGroup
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
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.focusRestorer
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.tv.material3.Border
import androidx.tv.material3.Button
import androidx.tv.material3.ButtonDefaults
import androidx.tv.material3.ClickableSurfaceDefaults
import androidx.tv.material3.Icon
import androidx.tv.material3.IconButton
import androidx.tv.material3.IconButtonDefaults
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Surface
import androidx.tv.material3.Text
import coil3.ImageLoader
import coil3.compose.AsyncImage
import coil3.compose.LocalPlatformContext
import coil3.request.ImageRequest
import coil3.size.Precision
import coil3.size.Scale
import coil3.size.Size as CoilSize
import com.jagapathi.immichtv.R
import com.jagapathi.immichtv.data.PhotoQuality
import com.jagapathi.immichtv.model.ImmichAssetDetailDto
import com.jagapathi.immichtv.ui.components.UiText
import com.jagapathi.immichtv.ui.components.asString
import com.jagapathi.immichtv.ui.components.tryRequestFocus

internal sealed interface AssetDetailState {
    data object Idle : AssetDetailState
    data object Loading : AssetDetailState
    data class Loaded(val detail: ImmichAssetDetailDto) : AssetDetailState
    data class Error(val message: UiText) : AssetDetailState
}

internal sealed interface StackLoadState {
    data object Loading : StackLoadState
    data class Loaded(val stackId: String, val assets: List<TimelineAsset>) : StackLoadState
    data class Error(val message: UiText) : StackLoadState
}

/** Compact TV action bar shown below photo details when the user presses Down on a photo. */
@Composable
internal fun PhotoActionBar(
    canStartSlideshow: Boolean,
    hasLivePhoto: Boolean,
    isPlayingLivePhoto: Boolean,
    stackCount: Int,
    isStackOpen: Boolean,
    hasDetails: Boolean,
    requestFocus: Boolean,
    onFocusRequested: () -> Unit,
    onStartSlideshow: () -> Unit,
    onToggleLivePhoto: () -> Unit,
    onToggleStack: () -> Unit,
    onOpenDetails: () -> Unit,
    modifier: Modifier = Modifier
) {
    val firstActionFocus = remember { FocusRequester() }
    val currentOnFocusRequested by rememberUpdatedState(onFocusRequested)
    val hasAnyAction = canStartSlideshow || hasLivePhoto || stackCount > 1 || hasDetails
    if (!hasAnyAction) return

    if (requestFocus) {
        LaunchedEffect(Unit) {
            firstActionFocus.tryRequestFocus()
            currentOnFocusRequested()
        }
    }

    var assignedFirst = false
    fun nextPillModifier(): Modifier = if (!assignedFirst) {
        assignedFirst = true
        Modifier.focusRequester(firstActionFocus)
    } else {
        Modifier
    }

    Row(
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
        modifier = modifier
            .focusGroup()
            .focusRestorer(firstActionFocus)
    ) {
        if (canStartSlideshow) {
            ViewerActionPill(
                icon = R.drawable.ic_slideshow,
                label = stringResource(R.string.slideshow),
                onClick = onStartSlideshow,
                modifier = nextPillModifier()
            )
        }
        if (hasLivePhoto) {
            ViewerActionPill(
                icon = R.drawable.ic_motion_photos_on,
                label = stringResource(if (isPlayingLivePhoto) R.string.live_photo_stop else R.string.live_photo_play),
                highlighted = isPlayingLivePhoto,
                onClick = onToggleLivePhoto,
                modifier = nextPillModifier()
            )
        }
        if (stackCount > 1) {
            ViewerActionPill(
                icon = R.drawable.ic_layers,
                label = stringResource(if (isStackOpen) R.string.stack_close else R.string.stack_open, stackCount),
                highlighted = isStackOpen,
                onClick = onToggleStack,
                modifier = nextPillModifier()
            )
        }
        if (hasDetails) {
            ViewerActionPill(
                icon = R.drawable.ic_info,
                label = stringResource(R.string.viewer_details),
                onClick = onOpenDetails,
                modifier = nextPillModifier()
            )
        }
    }
}

/** Compact HUD shown at the bottom of the screen during Slideshow mode when focused or paused. */
@Composable
internal fun SlideshowControlsBar(
    isPaused: Boolean,
    shuffle: Boolean,
    intervalSeconds: Int,
    requestFocus: Boolean,
    onFocusRequested: () -> Unit,
    onPrevious: () -> Unit,
    onTogglePause: () -> Unit,
    onNext: () -> Unit,
    onToggleShuffle: () -> Unit,
    onCycleInterval: () -> Unit,
    onStop: () -> Unit,
    modifier: Modifier = Modifier
) {
    val pauseFocus = remember { FocusRequester() }
    val currentOnFocusRequested by rememberUpdatedState(onFocusRequested)
    if (requestFocus) {
        LaunchedEffect(Unit) {
            pauseFocus.tryRequestFocus()
            currentOnFocusRequested()
        }
    }

    Row(
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
        modifier = modifier
            .focusGroup()
            .focusRestorer(pauseFocus)
    ) {
        ControlButton(
            icon = R.drawable.ic_skip_previous,
            label = R.string.previous,
            onClick = onPrevious
        )
        ControlButton(
            icon = if (isPaused) R.drawable.ic_play_arrow else R.drawable.ic_pause,
            label = if (isPaused) R.string.play else R.string.pause,
            onClick = onTogglePause,
            modifier = Modifier.focusRequester(pauseFocus)
        )
        ControlButton(
            icon = R.drawable.ic_skip_next,
            label = R.string.next,
            onClick = onNext
        )
        ViewerActionPill(
            icon = R.drawable.ic_shuffle,
            label = stringResource(if (shuffle) R.string.slideshow_shuffle_on else R.string.slideshow_shuffle_off),
            highlighted = shuffle,
            onClick = onToggleShuffle
        )
        ViewerActionPill(
            icon = R.drawable.ic_timer,
            label = stringResource(R.string.slideshow_interval_seconds, intervalSeconds),
            onClick = onCycleInterval
        )
        ViewerActionPill(
            icon = R.drawable.ic_stop,
            label = stringResource(R.string.slideshow_stop),
            onClick = onStop
        )
    }
}

/** Horizontal filmstrip of sibling assets in a stack, letting the user inspect each shot. */
@Composable
internal fun StackStrip(
    expectedStackId: String,
    state: StackLoadState,
    selectedAssetId: String,
    thumbnailUrl: (assetId: String) -> String?,
    imageLoader: ImageLoader,
    onSelectAsset: (TimelineAsset) -> Unit,
    onRetry: () -> Unit,
    onClose: () -> Unit,
    modifier: Modifier = Modifier
) {
    val listState = rememberLazyListState()
    val activeFocus = remember { FocusRequester() }
    val retryFocus = remember { FocusRequester() }
    val currentOnClose by rememberUpdatedState(onClose)

    // Never render a previous stack's loaded strip while switching to a new stack.
    val effectiveState = if (state is StackLoadState.Loaded && state.stackId != expectedStackId) {
        StackLoadState.Loading
    } else {
        state
    }

    Box(
        modifier = modifier
            .fillMaxWidth()
            .background(Color.Black.copy(alpha = 0.78f), RoundedCornerShape(14.dp))
            .padding(horizontal = 16.dp, vertical = 12.dp)
            .onKeyEvent { event ->
                if (event.type == KeyEventType.KeyDown && event.key == Key.DirectionUp) {
                    currentOnClose()
                    true
                } else {
                    false
                }
            }
    ) {
        when (effectiveState) {
            StackLoadState.Loading -> Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                modifier = Modifier.padding(vertical = 18.dp, horizontal = 8.dp)
            ) {
                CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp, color = Color.White)
                Text(
                    text = stringResource(R.string.stack_loading),
                    style = MaterialTheme.typography.bodyMedium,
                    color = Color.White
                )
            }
            is StackLoadState.Error -> {
                LaunchedEffect(effectiveState) { retryFocus.tryRequestFocus() }
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    modifier = Modifier.padding(vertical = 8.dp)
                ) {
                    Text(
                        text = effectiveState.message.asString(),
                        style = MaterialTheme.typography.bodyMedium,
                        color = Color.White.copy(alpha = 0.85f),
                        modifier = Modifier.weight(1f)
                    )
                    Button(
                        onClick = onRetry,
                        colors = ButtonDefaults.colors(
                            containerColor = Color.White.copy(alpha = 0.18f),
                            contentColor = Color.White,
                            focusedContainerColor = Color.White,
                            focusedContentColor = Color.Black
                        ),
                        modifier = Modifier.focusRequester(retryFocus)
                    ) {
                        Text(stringResource(R.string.retry))
                    }
                }
            }
            is StackLoadState.Loaded -> {
                val assets = effectiveState.assets
                if (assets.isEmpty()) {
                    LaunchedEffect(expectedStackId) { currentOnClose() }
                    return@Box
                }
                val selectedIndex = assets.indexOfFirst { it.id == selectedAssetId }.coerceAtLeast(0)
                LaunchedEffect(effectiveState.stackId, assets) {
                    listState.scrollToItem(selectedIndex)
                    activeFocus.tryRequestFocus()
                }
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = stringResource(R.string.stack_count, assets.size),
                        style = MaterialTheme.typography.labelLarge,
                        color = Color.White.copy(alpha = 0.85f)
                    )
                    LazyRow(
                        state = listState,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        contentPadding = PaddingValues(horizontal = 4.dp, vertical = 4.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .focusGroup()
                            .focusRestorer(activeFocus)
                    ) {
                        itemsIndexed(assets, key = { _, item -> item.id }) { index, item ->
                            val isSelected = item.id == selectedAssetId
                            val context = LocalPlatformContext.current
                            val url = thumbnailUrl(item.id)
                            val request = remember(url, context) {
                                ImageRequest.Builder(context)
                                    .data(url)
                                    .size(CoilSize(240, 180))
                                    .scale(Scale.FILL)
                                    .precision(Precision.INEXACT)
                                    .build()
                            }
                            Surface(
                                onClick = { onSelectAsset(item) },
                                shape = ClickableSurfaceDefaults.shape(RoundedCornerShape(10.dp)),
                                scale = ClickableSurfaceDefaults.scale(focusedScale = 1.06f),
                                border = ClickableSurfaceDefaults.border(
                                    border = if (isSelected) {
                                        Border(BorderStroke(2.dp, Color.White.copy(alpha = 0.85f)), shape = RoundedCornerShape(10.dp))
                                    } else {
                                        Border.None
                                    },
                                    focusedBorder = Border(BorderStroke(3.dp, Color.White), shape = RoundedCornerShape(10.dp))
                                ),
                                colors = ClickableSurfaceDefaults.colors(
                                    containerColor = Color.White.copy(alpha = 0.1f),
                                    focusedContainerColor = Color.White.copy(alpha = 0.2f)
                                ),
                                modifier = Modifier
                                    .width(104.dp)
                                    .height(74.dp)
                                    .then(if (index == selectedIndex) Modifier.focusRequester(activeFocus) else Modifier)
                                    .onFocusChanged { focusState ->
                                        if (focusState.isFocused && item.id != selectedAssetId) {
                                            onSelectAsset(item)
                                        }
                                    }
                            ) {
                                Box(modifier = Modifier.fillMaxSize()) {
                                    AsyncImage(
                                        model = request,
                                        imageLoader = imageLoader,
                                        contentDescription = null,
                                        contentScale = ContentScale.Crop,
                                        modifier = Modifier.fillMaxSize()
                                    )
                                    if (!item.isImage) {
                                        Icon(
                                            painter = painterResource(R.drawable.ic_play_arrow),
                                            contentDescription = null,
                                            tint = Color.White,
                                            modifier = Modifier
                                                .align(Alignment.TopEnd)
                                                .padding(4.dp)
                                                .size(16.dp)
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

/** Translucent right-side panel showing full EXIF, file, camera, location, and tagged-people metadata. */
@Composable
internal fun AssetInfoDrawer(
    asset: TimelineAsset,
    detailState: AssetDetailState,
    formats: TimelineDateFormats,
    requestedQuality: PhotoQuality,
    usedFallbackPreview: Boolean,
    onRetry: () -> Unit,
    onClose: () -> Unit,
    modifier: Modifier = Modifier
) {
    val closeFocus = remember { FocusRequester() }
    LaunchedEffect(Unit) { closeFocus.tryRequestFocus() }

    val detail = (detailState as? AssetDetailState.Loaded)?.detail?.takeIf { it.id == asset.id }
    val exif = detail?.exifInfo
    val width = exif?.exifImageWidth ?: detail?.width
    val height = exif?.exifImageHeight ?: detail?.height
    val dimensions = remember(width, height) { AssetExifFormatter.formatDimensionsAndMegapixels(width, height) }
    val fileSize = remember(exif?.fileSizeInByte) { AssetExifFormatter.formatFileSize(exif?.fileSizeInByte) }
    val cameraName = remember(exif?.make, exif?.model) { AssetExifFormatter.formatCameraName(exif?.make, exif?.model) }
    val exposure = remember(exif?.fNumber, exif?.exposureTime, exif?.focalLength, exif?.iso) {
        AssetExifFormatter.formatExposureSummary(exif?.fNumber, exif?.exposureTime, exif?.focalLength, exif?.iso)
    }
    val location = remember(exif?.city, exif?.state, exif?.country, asset.city, asset.country) {
        AssetExifFormatter.formatLocation(
            city = exif?.city ?: asset.city,
            state = exif?.state,
            country = exif?.country ?: asset.country
        )
    }
    val coordinates = remember(exif?.latitude, exif?.longitude) {
        AssetExifFormatter.formatCoordinates(exif?.latitude, exif?.longitude)
    }
    val people = remember(detail) { detail?.let(AssetExifFormatter::formatPeopleNames) }
    val description = exif?.description?.trim()?.takeIf { it.isNotEmpty() }

    Column(
        modifier = modifier
            .width(DrawerWidth)
            .fillMaxHeight()
            .background(DrawerBackground)
            .border(width = 1.dp, color = Color.White.copy(alpha = 0.12f))
            .padding(horizontal = 24.dp, vertical = 28.dp)
            .onKeyEvent { event ->
                if (event.type == KeyEventType.KeyDown &&
                    (event.key == Key.DirectionLeft || event.key == Key.Info || event.key == Key.Menu)
                ) {
                    onClose()
                    true
                } else {
                    false
                }
            }
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 4.dp)
        ) {
            Text(
                text = stringResource(R.string.viewer_details),
                style = MaterialTheme.typography.headlineSmall,
                color = Color.White
            )
            IconButton(
                onClick = onClose,
                colors = IconButtonDefaults.colors(
                    containerColor = Color.White.copy(alpha = 0.14f),
                    contentColor = Color.White,
                    focusedContainerColor = Color.White,
                    focusedContentColor = Color.Black
                ),
                modifier = Modifier.focusRequester(closeFocus)
            ) {
                Icon(
                    painter = painterResource(R.drawable.ic_close),
                    contentDescription = stringResource(R.string.close)
                )
            }
        }

        Spacer(modifier = Modifier.height(14.dp))

        val livePhotoLabel = stringResource(R.string.live_photo)
        val videoLabel = stringResource(R.string.video)
        val stackCountLabel = if (asset.stackCount > 1) stringResource(R.string.stack_count, asset.stackCount) else null
        val filePrimary = detail?.originalFileName?.takeIf { it.isNotBlank() }
            ?: if (asset.isImage) livePhotoLabel.takeIf { asset.livePhotoVideoId != null } else videoLabel
        val fileSpecs = listOfNotNull(
            dimensions,
            fileSize,
            if (!asset.isImage) asset.duration?.let(::formatDuration) else null,
            if (asset.isImage && asset.livePhotoVideoId != null && filePrimary != livePhotoLabel) livePhotoLabel else null,
            stackCountLabel
        ).joinToString(" · ").takeIf { it.isNotEmpty() }

        LazyColumn(
            verticalArrangement = Arrangement.spacedBy(12.dp),
            contentPadding = PaddingValues(start = 6.dp, end = 6.dp, top = 4.dp, bottom = 24.dp),
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
        ) {
            item(key = "date") {
                DetailRow(
                    label = stringResource(R.string.viewer_detail_date),
                    primary = formats.fullDate(asset.takenAt),
                    secondary = formats.time(asset.takenAt)
                )
            }

            if (description != null) {
                item(key = "description") {
                    DetailRow(
                        label = stringResource(R.string.viewer_detail_description),
                        primary = description
                    )
                }
            }

            if (filePrimary != null || fileSpecs != null) {
                item(key = "file") {
                    DetailRow(
                        label = stringResource(R.string.viewer_detail_file),
                        primary = filePrimary ?: fileSpecs.orEmpty(),
                        secondary = if (filePrimary != null) fileSpecs else null
                    )
                }
            }

            if (asset.isImage) {
                item(key = "quality") {
                    val qualityRes = when {
                        requestedQuality == PhotoQuality.Fullsize && usedFallbackPreview ->
                            R.string.viewer_quality_fullsize_fallback
                        requestedQuality == PhotoQuality.Fullsize -> R.string.viewer_quality_fullsize
                        else -> R.string.viewer_quality_preview
                    }
                    DetailRow(
                        label = stringResource(R.string.viewer_detail_quality),
                        primary = stringResource(qualityRes)
                    )
                }
            }

            val lens = exif?.lensModel?.trim()?.takeIf { it.isNotEmpty() }
            if (cameraName != null || lens != null || exposure != null) {
                item(key = "camera") {
                    DetailRow(
                        label = stringResource(R.string.viewer_detail_camera),
                        primary = cameraName ?: lens ?: exposure.orEmpty(),
                        secondary = listOfNotNull(
                            lens?.takeIf { cameraName != null },
                            exposure?.takeIf { cameraName != null || lens != null }
                        ).joinToString("\n").takeIf { it.isNotEmpty() }
                    )
                }
            }

            if (location != null || coordinates != null) {
                item(key = "location") {
                    DetailRow(
                        label = stringResource(R.string.viewer_detail_location),
                        primary = location ?: coordinates.orEmpty(),
                        secondary = if (location != null) coordinates else null
                    )
                }
            }

            if (people != null) {
                item(key = "people") {
                    DetailRow(
                        label = stringResource(R.string.viewer_detail_people),
                        primary = people
                    )
                }
            }

            when (detailState) {
                AssetDetailState.Loading -> item(key = "loading") {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        modifier = Modifier.padding(top = 8.dp)
                    ) {
                        CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp, color = Color.White)
                        Text(
                            text = stringResource(R.string.viewer_details),
                            style = MaterialTheme.typography.bodySmall,
                            color = Color.White.copy(alpha = 0.7f)
                        )
                    }
                }
                is AssetDetailState.Error -> item(key = "error") {
                    Column(
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(10.dp))
                            .background(Color.White.copy(alpha = 0.08f))
                            .padding(14.dp)
                    ) {
                        Text(
                            text = detailState.message.asString(),
                            style = MaterialTheme.typography.bodySmall,
                            color = Color.White.copy(alpha = 0.85f)
                        )
                        Button(
                            onClick = {
                                // Move focus back to Close before the Retry button unmounts into Loading.
                                closeFocus.tryRequestFocus()
                                onRetry()
                            },
                            colors = ButtonDefaults.colors(
                                containerColor = Color.White.copy(alpha = 0.16f),
                                contentColor = Color.White,
                                focusedContainerColor = Color.White,
                                focusedContentColor = Color.Black
                            )
                        ) {
                            Text(stringResource(R.string.retry))
                        }
                    }
                }
                else -> Unit
            }
        }
    }
}

@Composable
private fun DetailRow(
    label: String,
    primary: String,
    secondary: String? = null
) {
    Surface(
        onClick = {},
        shape = ClickableSurfaceDefaults.shape(RoundedCornerShape(10.dp)),
        scale = ClickableSurfaceDefaults.scale(focusedScale = 1.02f),
        colors = ClickableSurfaceDefaults.colors(
            containerColor = Color.White.copy(alpha = 0.06f),
            focusedContainerColor = Color.White.copy(alpha = 0.16f),
            contentColor = Color.White,
            focusedContentColor = Color.White
        ),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp)) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium,
                color = Color.White.copy(alpha = 0.62f)
            )
            Spacer(modifier = Modifier.height(2.dp))
            Text(
                text = primary,
                style = MaterialTheme.typography.bodyLarge,
                color = Color.White,
                maxLines = 4,
                overflow = TextOverflow.Ellipsis
            )
            if (!secondary.isNullOrBlank()) {
                Spacer(modifier = Modifier.height(2.dp))
                Text(
                    text = secondary,
                    style = MaterialTheme.typography.bodySmall,
                    color = Color.White.copy(alpha = 0.78f),
                    maxLines = 3,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

@Composable
internal fun ViewerActionPill(
    @DrawableRes icon: Int,
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    highlighted: Boolean = false
) {
    Surface(
        onClick = onClick,
        shape = ClickableSurfaceDefaults.shape(RoundedCornerShape(24.dp)),
        scale = ClickableSurfaceDefaults.scale(focusedScale = 1.06f),
        colors = ClickableSurfaceDefaults.colors(
            containerColor = if (highlighted) Color.White.copy(alpha = 0.30f) else Color.White.copy(alpha = 0.15f),
            contentColor = Color.White,
            focusedContainerColor = Color.White,
            focusedContentColor = Color.Black
        ),
        modifier = modifier
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp)
        ) {
            Icon(
                painter = painterResource(icon),
                contentDescription = null,
                modifier = Modifier.size(18.dp)
            )
            Text(
                text = label,
                style = MaterialTheme.typography.labelLarge,
                maxLines = 1,
                softWrap = false
            )
        }
    }
}

private val DrawerWidth = 390.dp
private val DrawerBackground = Color(0xEC111318)
