package com.jagapathi.immichtv.ui.timeline

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.LocalBringIntoViewSpec
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.layout.LazyLayoutCacheWindow
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.paint
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.focusRestorer
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.MeasurePolicy
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import androidx.media3.common.Player
import androidx.tv.material3.Button
import androidx.tv.material3.ButtonDefaults
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import coil3.ImageLoader
import coil3.PlatformContext
import coil3.SingletonImageLoader
import coil3.compose.LocalPlatformContext
import coil3.compose.rememberAsyncImagePainter
import coil3.memory.MemoryCache
import coil3.request.ImageRequest
import coil3.request.crossfade
import coil3.size.Precision
import coil3.size.Scale
import coil3.size.Size as CoilSize
import com.jagapathi.immichtv.R
import com.jagapathi.immichtv.ui.components.ColumnFocus
import com.jagapathi.immichtv.ui.components.GridRows
import com.jagapathi.immichtv.ui.components.TvBringIntoViewSpec
import com.jagapathi.immichtv.ui.components.UiText
import com.jagapathi.immichtv.ui.components.asString
import com.jagapathi.immichtv.ui.components.clipDrawing
import com.jagapathi.immichtv.ui.components.columnFocus
import com.jagapathi.immichtv.ui.components.requestFocusWithRetry
import com.jagapathi.immichtv.ui.components.tryRequestFocus
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import java.time.YearMonth

/**
 * A 7-column TV photo/video grid backed by a flat paginated list of [TimelineAsset]s (used by
 * Smart Search results and Place pages) that opens into [AssetViewer] on click.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun AssetResultGrid(
    assets: List<TimelineAsset>,
    apiBaseUrl: String,
    thumbnailUrl: (assetId: String) -> String?,
    previewUrl: (assetId: String) -> String?,
    videoUrl: (assetId: String) -> String?,
    createPlayer: () -> Player,
    modifier: Modifier = Modifier,
    hasMore: Boolean = false,
    isLoadingMore: Boolean = false,
    loadMoreError: UiText? = null,
    loadMoreSessionExpired: Boolean = false,
    onLoadMore: () -> Unit = {},
    onSignInAgain: (() -> Unit)? = null,
    requestInitialFocus: Boolean = false,
    onViewerOpenChange: (Boolean) -> Unit = {},
    fullsizeUrl: ((assetId: String) -> String?)? = null,
    viewerPreferences: com.jagapathi.immichtv.data.ViewerPreferences = com.jagapathi.immichtv.data.ViewerPreferences(),
    slideshowPreferences: com.jagapathi.immichtv.data.SlideshowPreferences = com.jagapathi.immichtv.data.SlideshowPreferences(),
    onUpdateSlideshowPreferences: (((com.jagapathi.immichtv.data.SlideshowPreferences) -> com.jagapathi.immichtv.data.SlideshowPreferences) -> Unit)? = null,
    loadAssetInfo: (suspend (assetId: String) -> com.jagapathi.immichtv.model.ImmichAssetDetailDto)? = null,
    loadStack: (suspend (stackId: String) -> List<TimelineAsset>)? = null
) {
    val columns = TimelineDefaults.Columns
    val rowCount = remember(assets.size) { (assets.size + columns - 1) / columns }
    val cacheWindow = remember { LazyLayoutCacheWindow(ahead = ResultCacheWindowAhead, behind = ResultCacheWindowBehind) }
    val listState = rememberLazyListState()
    val scope = rememberCoroutineScope()
    val currentAssets by rememberUpdatedState(assets)
    val currentHasMore by rememberUpdatedState(hasMore)
    val currentIsLoadingMore by rememberUpdatedState(isLoadingMore)
    val currentLoadMoreError by rememberUpdatedState(loadMoreError)
    val currentOnLoadMore by rememberUpdatedState(onLoadMore)
    val currentOnViewerOpenChange by rememberUpdatedState(onViewerOpenChange)

    val context = LocalPlatformContext.current
    val imageLoader = remember(context) { SingletonImageLoader.get(context) }
    val density = LocalDensity.current
    val initialWindowWidthPx = LocalWindowInfo.current.containerSize.width
    var containerWidthPx by remember { mutableIntStateOf(initialWindowWidthPx) }
    val tileSize = remember(containerWidthPx, density) {
        val available = with(density) {
            containerWidthPx - TimelineDefaults.HorizontalPadding.roundToPx() * 2 -
                TimelineDefaults.TileSpacing.roundToPx() * (columns - 1)
        }
        val px = (available / columns).coerceAtLeast(1)
        CoilSize(px, px)
    }

    var pendingFocusIndex by remember { mutableStateOf<Int?>(null) }
    val pendingFocusRequester = remember { FocusRequester() }
    val gridFocusRequester = remember { FocusRequester() }
    var viewerStartIndex by remember { mutableStateOf<Int?>(null) }

    DisposableEffect(viewerStartIndex != null) {
        currentOnViewerOpenChange(viewerStartIndex != null)
        onDispose { currentOnViewerOpenChange(false) }
    }

    val dateFormats = rememberTimelineDateFormats()
    val badges = rememberTileBadges()
    val colorScheme = MaterialTheme.colorScheme
    val placeholderColor = colorScheme.surfaceVariant
    val focusColor = colorScheme.onSurface
    val focusBorder = remember(focusColor) { BorderStroke(ResultTileFocusBorderWidth, focusColor) }
    val gridRows by rememberUpdatedState(
        remember(assets.size) { flatAssetGridRows(assets.size, columns) }
    )
    val columnFocus = remember {
        ColumnFocus(isScrolling = { listState.isScrollInProgress }) { gridRows }
    }

    if (requestInitialFocus) {
        LaunchedEffect(assets.isNotEmpty()) {
            if (assets.isNotEmpty() && listState.firstVisibleItemIndex == 0) {
                pendingFocusIndex = 0
            }
        }
    }

    // Automatically request the next page whenever scrolling near the end or after a page completes
    // without increasing rowCount (e.g. a small page filling into an existing partial row).
    LaunchedEffect(listState, rowCount, assets.size, hasMore, isLoadingMore, loadMoreError) {
        if (rowCount == 0 || !hasMore || isLoadingMore || loadMoreError != null) return@LaunchedEffect
        snapshotFlow {
            listState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: -1
        }.distinctUntilChanged().collect { lastVisible ->
            if (lastVisible >= rowCount - LoadMoreThresholdRows &&
                currentHasMore &&
                !currentIsLoadingMore &&
                currentLoadMoreError == null
            ) {
                currentOnLoadMore()
            }
        }
    }

    fun focusIndex(index: Int) {
        scope.launch {
            val coerced = index.coerceIn(0, (currentAssets.size - 1).coerceAtLeast(0))
            if (currentAssets.isEmpty()) return@launch
            val row = coerced / columns
            if (listState.layoutInfo.visibleItemsInfo.none { it.index == row }) {
                listState.scrollToItem(row)
            }
            pendingFocusIndex = coerced
        }
    }

    val isScrolledDown by remember { derivedStateOf { listState.firstVisibleItemIndex > 0 } }
    BackHandler(enabled = isScrolledDown && viewerStartIndex == null) {
        scope.launch {
            listState.scrollToItem(0)
            if (currentAssets.isNotEmpty()) pendingFocusIndex = 0
        }
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .onSizeChanged { if (it.width > 0) containerWidthPx = it.width }
    ) {
        CompositionLocalProvider(LocalBringIntoViewSpec provides TvBringIntoViewSpec) {
            LazyColumn(
                state = listState,
                cacheWindow = cacheWindow,
                contentPadding = PaddingValues(
                    start = TimelineDefaults.HorizontalPadding,
                    end = TimelineDefaults.HorizontalPadding,
                    top = 8.dp,
                    bottom = TimelineDefaults.HorizontalPadding
                ),
                verticalArrangement = Arrangement.spacedBy(TimelineDefaults.TileSpacing),
                modifier = Modifier
                    .fillMaxSize()
                    .focusRequester(gridFocusRequester)
                    .focusRestorer()
            ) {
                items(
                    count = rowCount,
                    key = { rowIndex -> "row:$rowIndex" },
                    contentType = { rowIndex ->
                        val start = rowIndex * columns
                        if (assets.size - start >= columns) 0 else 1
                    }
                ) { rowIndex ->
                    val start = rowIndex * columns
                    val count = minOf(columns, assets.size - start)
                    ResultTileRow {
                        for (offset in 0 until count) {
                            val assetIndex = start + offset
                            val asset = assets[assetIndex]
                            val url = if (apiBaseUrl.isNotEmpty()) {
                                "$apiBaseUrl/assets/${asset.id}/thumbnail?size=thumbnail"
                            } else {
                                thumbnailUrl(asset.id)
                            }
                            ResultAssetTile(
                                asset = asset,
                                index = assetIndex,
                                thumbnailUrl = url,
                                tileSize = tileSize,
                                context = context,
                                imageLoader = imageLoader,
                                placeholderColor = placeholderColor,
                                pendingFocusRequester = if (pendingFocusIndex == assetIndex) pendingFocusRequester else null,
                                onFocusRequested = { pendingFocusIndex = null },
                                onClick = { viewerStartIndex = assetIndex },
                                columnFocus = columnFocus,
                                badges = badges,
                                focusBorder = focusBorder
                            )
                        }
                    }
                }

                if (isLoadingMore) {
                    item(key = "loading_more", contentType = 2) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 20.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            CircularProgressIndicator(modifier = Modifier.size(28.dp))
                        }
                    }
                } else if (loadMoreError != null) {
                    item(key = "load_more_error", contentType = 3) {
                        val reauth = loadMoreSessionExpired && onSignInAgain != null
                        var retryFocused by remember { mutableStateOf(false) }
                        DisposableEffect(Unit) {
                            onDispose {
                                if (retryFocused && currentLoadMoreError == null && currentAssets.isNotEmpty()) {
                                    gridFocusRequester.tryRequestFocus()
                                }
                            }
                        }
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 16.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier
                                    .background(MaterialTheme.colorScheme.errorContainer, RoundedCornerShape(8.dp))
                                    .padding(start = 16.dp, end = 8.dp, top = 6.dp, bottom = 6.dp)
                            ) {
                                Text(
                                    text = loadMoreError.asString(),
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onErrorContainer,
                                    modifier = Modifier.weight(1f, fill = false)
                                )
                                Spacer(modifier = Modifier.width(12.dp))
                                Button(
                                    onClick = {
                                        if (reauth) {
                                            onSignInAgain()
                                        } else {
                                            if (currentAssets.isNotEmpty()) {
                                                focusIndex(currentAssets.lastIndex)
                                            }
                                            onLoadMore()
                                        }
                                    },
                                    colors = ButtonDefaults.colors(
                                        containerColor = MaterialTheme.colorScheme.onErrorContainer.copy(alpha = 0.15f),
                                        contentColor = MaterialTheme.colorScheme.onErrorContainer,
                                        focusedContainerColor = MaterialTheme.colorScheme.onErrorContainer,
                                        focusedContentColor = MaterialTheme.colorScheme.errorContainer
                                    ),
                                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
                                    modifier = Modifier.onFocusChanged { retryFocused = it.isFocused }
                                ) {
                                    Text(
                                        text = stringResource(if (reauth) R.string.auth_sign_in_again else R.string.retry),
                                        style = MaterialTheme.typography.labelMedium
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    viewerStartIndex?.let { startIndex ->
        val viewerLayout = remember(assets) {
            val yearMonth = assets.firstOrNull()?.takenAt?.let(YearMonth::from) ?: YearMonth.now()
            val month = TimelineMonth(
                bucket = "results",
                yearMonth = yearMonth,
                count = assets.size,
                assets = assets
            )
            TimelineLayout(listOf(month), columns)
        }
        AssetViewer(
            layout = viewerLayout,
            startPosition = AssetPosition(0, startIndex.coerceIn(0, (assets.size - 1).coerceAtLeast(0))),
            formats = dateFormats,
            thumbnailUrl = thumbnailUrl,
            previewUrl = previewUrl,
            videoUrl = videoUrl,
            createPlayer = createPlayer,
            onLoadMonth = {},
            onPositionChanged = { pos ->
                if (pos.index >= currentAssets.size - ViewerLoadMoreThreshold &&
                    currentHasMore &&
                    !currentIsLoadingMore &&
                    currentLoadMoreError == null
                ) {
                    currentOnLoadMore()
                }
            },
            onDismiss = { last ->
                viewerStartIndex = null
                focusIndex(last.index)
            },
            fullsizeUrl = fullsizeUrl,
            viewerPreferences = viewerPreferences,
            slideshowPreferences = slideshowPreferences,
            onUpdateSlideshowPreferences = onUpdateSlideshowPreferences,
            loadAssetInfo = loadAssetInfo,
            loadStack = loadStack
        )
    }
}

@Composable
private fun ResultAssetTile(
    asset: TimelineAsset,
    index: Int,
    thumbnailUrl: String?,
    tileSize: CoilSize,
    context: PlatformContext,
    imageLoader: ImageLoader,
    placeholderColor: Color,
    pendingFocusRequester: FocusRequester?,
    onFocusRequested: () -> Unit,
    onClick: () -> Unit,
    columnFocus: ColumnFocus<Int>,
    badges: TileBadges,
    focusBorder: BorderStroke
) {
    if (pendingFocusRequester != null) {
        val currentOnFocusRequested by rememberUpdatedState(onFocusRequested)
        LaunchedEffect(pendingFocusRequester, index) {
            pendingFocusRequester.requestFocusWithRetry()
            currentOnFocusRequested()
        }
    }

    val description = badges.contentDescriptionFor(asset)
    val request = remember(thumbnailUrl, tileSize, context) {
        ImageRequest.Builder(context)
            .data(thumbnailUrl)
            .memoryCacheKey(thumbnailUrl)
            .size(tileSize)
            .scale(Scale.FILL)
            .precision(Precision.INEXACT)
            .crossfade(false)
            .build()
    }
    val cachedInMemory = remember(thumbnailUrl, imageLoader) {
        thumbnailUrl != null && imageLoader.memoryCache?.get(MemoryCache.Key(thumbnailUrl)) != null
    }
    val placeholder = if (cachedInMemory) null else rememberThumbHashPlaceholder(asset.thumbhash)
    val onSuccess: ((coil3.compose.AsyncImagePainter.State.Success) -> Unit)? = remember(placeholder) {
        placeholder?.let { { _ -> it.cancel() } }
    }
    val painter = rememberAsyncImagePainter(
        model = request,
        imageLoader = imageLoader,
        placeholder = placeholder?.painter,
        onSuccess = onSuccess,
        contentScale = ContentScale.Crop
    )

    Box(
        modifier = Modifier
            .focusIndication(focusedGrowth = ResultTileFocusGrowth, border = focusBorder, shape = TimelineDefaults.TileShape)
            .then(if (pendingFocusRequester != null) Modifier.focusRequester(pendingFocusRequester) else Modifier)
            .columnFocus(index, columnFocus)
            .clickable(interactionSource = null, indication = null, onClick = onClick)
            .clipDrawing(TimelineDefaults.TileShape)
            .background(placeholderColor)
            .paint(painter, sizeToIntrinsics = false, contentScale = ContentScale.Crop)
            .assetBadges(asset, badges)
            .then(if (description == null) Modifier else Modifier.semantics { contentDescription = description })
    )
}

@Composable
private fun ResultTileRow(content: @Composable () -> Unit) {
    Layout(content = content, measurePolicy = ResultTileRowMeasurePolicy)
}

private val ResultTileRowMeasurePolicy = MeasurePolicy { measurables, constraints ->
    val columns = TimelineDefaults.Columns
    val spacing = TimelineDefaults.TileSpacing.roundToPx()
    val available = constraints.maxWidth - spacing * (columns - 1)
    val baseWidth = (available / columns).coerceAtLeast(0)
    val extra = available % columns
    val count = measurables.size
    val placeables = Array(count) { column ->
        val width = baseWidth + if (column < extra) 1 else 0
        measurables[column].measure(Constraints.fixed(width, baseWidth))
    }
    layout(constraints.maxWidth, if (count == 0) 0 else baseWidth) {
        var x = 0
        for (placeable in placeables) {
            placeable.place(x, 0)
            x += placeable.width + spacing
        }
    }
}

internal fun flatAssetGridRows(count: Int, columns: Int): GridRows<Int> = GridRows(
    columns = columns,
    itemCount = count,
    cellAt = { index -> index },
    indexOf = { key -> key.takeIf { it in 0 until count } }
)

private const val LoadMoreThresholdRows = 3
private const val ViewerLoadMoreThreshold = 5
private val ResultCacheWindowAhead = 280.dp
private val ResultCacheWindowBehind = 140.dp
private val ResultTileFocusBorderWidth = 3.dp
private val ResultTileFocusGrowth = TimelineDefaults.TileSpacing - ResultTileFocusBorderWidth / 2 - 1.dp
