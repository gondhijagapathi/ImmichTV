package com.jagapathi.immichtv.ui.timeline

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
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
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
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
import androidx.compose.runtime.key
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
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.MeasurePolicy
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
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
import coil3.request.Disposable
import coil3.request.ImageRequest
import coil3.request.crossfade
import coil3.size.Precision
import coil3.size.Scale
import coil3.size.Size as CoilSize
import com.jagapathi.immichtv.R
import com.jagapathi.immichtv.model.TimelineQuery
import com.jagapathi.immichtv.ui.components.ColumnFocus
import com.jagapathi.immichtv.ui.components.ErrorMessage
import com.jagapathi.immichtv.ui.components.TvBringIntoViewSpec
import com.jagapathi.immichtv.ui.components.asString
import com.jagapathi.immichtv.ui.components.clipDrawing
import com.jagapathi.immichtv.ui.components.columnFocus
import com.jagapathi.immichtv.ui.components.requestFocusWithRetry
import com.jagapathi.immichtv.ui.components.tryRequestFocus
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import java.time.LocalDate
import java.time.YearMonth
import kotlin.math.abs
import kotlin.time.Duration

/**
 * A photo library screen in the style of the Immich apps: a grid of photos grouped by month and
 * day, a scrubber on the right for jumping through time, and a full-screen viewer.
 *
 * Everything is driven by [query], so the same component can show the whole library, an album,
 * a person or favorites. [emptyText] is shown when there are no photos, and [header] above the
 * photos, scrolling with them, e.g. for memories.
 *
 * [requestInitialFocus] focuses the first photo once loaded, or the retry button if loading fails,
 * for screens where the timeline is the only thing to focus.
 */
@Composable
fun PhotoTimeline(
    query: TimelineQuery,
    modifier: Modifier = Modifier,
    emptyText: String = stringResource(R.string.timeline_empty),
    requestInitialFocus: Boolean = false,
    refreshTick: Int = 0,
    onRefreshingChange: (Boolean) -> Unit = {},
    onSignInAgain: (() -> Unit)? = null,
    suppressAutoRefresh: Boolean = false,
    header: (@Composable () -> Unit)? = null,
    viewModel: TimelineViewModel? = null
) {
    val resolvedViewModel = viewModel ?: hiltViewModel<TimelineViewModel, TimelineViewModel.Factory>(
        key = "PhotoTimeline:$query"
    ) { factory -> factory.create(query) }
    val state by resolvedViewModel.state.collectAsStateWithLifecycle()
    val isRefreshing by resolvedViewModel.isRefreshing.collectAsStateWithLifecycle()
    val currentOnRefreshingChange by rememberUpdatedState(onRefreshingChange)
    val currentSuppressAutoRefresh by rememberUpdatedState(suppressAutoRefresh)
    var handledRefreshTick by remember { mutableIntStateOf(refreshTick) }
    var isViewerOpen by remember { mutableStateOf(false) }
    var contentHasFocus by remember { mutableStateOf(false) }
    var lastStateKey by remember { mutableStateOf<Any?>(null) }
    var pendingRefocusAfterLoad by remember { mutableStateOf(false) }
    var refocusContent by remember { mutableStateOf(false) }
    val stateKey: Any = when (val current = state) {
        is TimelineUiState.Ready -> current.loadId
        is TimelineUiState.Error -> "error:${current.isSessionExpired}"
        TimelineUiState.Loading -> "loading"
    }
    if (stateKey != lastStateKey) {
        if (state is TimelineUiState.Loading) {
            pendingRefocusAfterLoad = pendingRefocusAfterLoad || contentHasFocus
            refocusContent = false
        } else {
            refocusContent = lastStateKey != null && (contentHasFocus || pendingRefocusAfterLoad)
            pendingRefocusAfterLoad = false
        }
        lastStateKey = stateKey
    }
    val shouldRequestFocus = requestInitialFocus || refocusContent

    LaunchedEffect(isRefreshing) { currentOnRefreshingChange(isRefreshing) }
    DisposableEffect(Unit) { onDispose { currentOnRefreshingChange(false) } }
    LaunchedEffect(refreshTick) {
        if (refreshTick != handledRefreshTick) {
            handledRefreshTick = refreshTick
            resolvedViewModel.refresh()
        }
    }
    LifecycleEventEffect(Lifecycle.Event.ON_START) {
        if (!isViewerOpen && !currentSuppressAutoRefresh) resolvedViewModel.refreshIfStale()
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .onFocusChanged { contentHasFocus = it.hasFocus },
        contentAlignment = Alignment.Center
    ) {
        when (val current = state) {
            TimelineUiState.Loading -> CircularProgressIndicator()
            is TimelineUiState.Error -> {
                val reauth = current.isSessionExpired && onSignInAgain != null
                ErrorMessage(
                    message = current.message.asString(),
                    actionLabel = stringResource(if (reauth) R.string.auth_sign_in_again else R.string.retry),
                    onAction = if (reauth) onSignInAgain else resolvedViewModel::retry,
                    requestFocus = shouldRequestFocus
                )
            }
            is TimelineUiState.Ready -> if (current.layout.months.isEmpty() && header == null) {
                Text(
                    text = emptyText,
                    style = MaterialTheme.typography.bodyLarge,
                    textAlign = TextAlign.Center
                )
            } else {
                // Keyed by loadId so resuming straight into a newly loaded timeline (e.g. after a
                // background reload) resets scroll state and restarts month loading instead of
                // keeping unloaded placeholder squares.
                key(current.loadId) {
                    TimelineContent(
                        layout = current.layout,
                        apiBaseUrl = current.apiBaseUrl,
                        viewModel = resolvedViewModel,
                        requestInitialFocus = shouldRequestFocus,
                        onSignInAgain = onSignInAgain,
                        onViewerOpenChange = { isViewerOpen = it },
                        header = header
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun TimelineContent(
    layout: TimelineLayout,
    apiBaseUrl: String,
    viewModel: TimelineViewModel,
    requestInitialFocus: Boolean,
    onSignInAgain: (() -> Unit)?,
    onViewerOpenChange: (Boolean) -> Unit,
    header: (@Composable () -> Unit)?
) {
    // Keep ~2 rows pre-composed ahead (via pausable prefetch during idle frame time) and ~1 row
    // behind so reversing direction doesn't recompose or tear down tiles.
    val cacheWindow = remember { LazyLayoutCacheWindow(ahead = CacheWindowAhead, behind = CacheWindowBehind) }
    val listState = rememberLazyListState()
    val scope = rememberCoroutineScope()
    val currentLayout by rememberUpdatedState(layout)
    // List indices are shifted by one when there's a header above the photos.
    val itemOffset = if (header != null) 1 else 0

    val context = LocalPlatformContext.current
    val imageLoader = remember(context) { SingletonImageLoader.get(context) }
    val density = LocalDensity.current
    val initialWindowWidthPx = LocalWindowInfo.current.containerSize.width
    var containerWidthPx by remember { mutableIntStateOf(initialWindowWidthPx) }
    val tileSize = remember(containerWidthPx, density) {
        val available = with(density) {
            containerWidthPx - TimelineDefaults.HorizontalPadding.roundToPx() -
                TimelineDefaults.ScrubberWidth.roundToPx() -
                TimelineDefaults.TileSpacing.roundToPx() * (TimelineDefaults.Columns - 1)
        }
        val px = (available / TimelineDefaults.Columns).coerceAtLeast(1)
        CoilSize(px, px)
    }

    // A tile asks for focus when it's composed with this key, e.g. after closing the viewer.
    var pendingFocusKey by remember { mutableStateOf<String?>(null) }
    // One shared FocusRequester attached only to the single tile waiting for focus, instead of
    // allocating a FocusRequester and modifier node for every tile in the grid.
    val pendingFocusRequester = remember { FocusRequester() }
    // Focuses the grid's last focused photo, through its focusRestorer.
    val gridFocusRequester = remember { FocusRequester() }
    var viewerPosition by remember { mutableStateOf<AssetPosition?>(null) }
    val currentOnViewerOpenChange by rememberUpdatedState(onViewerOpenChange)
    DisposableEffect(viewerPosition != null) {
        currentOnViewerOpenChange(viewerPosition != null)
        onDispose { currentOnViewerOpenChange(false) }
    }
    val monthError by viewModel.monthError.collectAsStateWithLifecycle()

    // Made once here rather than in each header, scrubber, or viewer: building formats is slow.
    val dateFormats = rememberTimelineDateFormats()
    var today by remember { mutableStateOf(LocalDate.now()) }
    LifecycleEventEffect(Lifecycle.Event.ON_START) { today = LocalDate.now() }

    // Shared by every tile, so tiles whose photo didn't change skip recomposing when a month loads.
    val openViewer = remember { { position: AssetPosition -> viewerPosition = position } }
    val onTileFocusRequested = remember { { pendingFocusKey = null } }
    val badges = rememberTileBadges()
    val colorScheme = MaterialTheme.colorScheme
    val placeholderColor = colorScheme.surfaceVariant
    val focusColor = colorScheme.onSurface
    val focusBorder = remember(focusColor) { BorderStroke(TileFocusBorderWidth, focusColor) }
    val columnFocus = remember {
        ColumnFocus(isScrolling = { listState.isScrollInProgress }) { currentLayout.gridRows() }
    }

    // Load the months on screen plus one either side, starting immediately on open so the first
    // screen doesn't sit idle waiting out the scrub debounce.
    LaunchedEffect(listState, itemOffset) {
        if (currentLayout.months.isNotEmpty()) {
            val initial = currentLayout.monthAt(listState.firstVisibleItemIndex - itemOffset)
            viewModel.loadMonths(initial..(initial + 1))
        }
        var isFirstVisibleRange = true
        snapshotFlow {
            val visible = listState.layoutInfo.visibleItemsInfo
            if (visible.isEmpty()) {
                IntRange.EMPTY
            } else {
                val first = currentLayout.monthAt(visible.first().index - itemOffset)
                val last = currentLayout.monthAt(visible.last().index - itemOffset)
                (first - 1)..(last + 1)
            }
        }.distinctUntilChanged().collectLatest { range ->
            if (range.isEmpty()) return@collectLatest
            if (isFirstVisibleRange) {
                isFirstVisibleRange = false
            } else {
                // Skip months that only flash by while scrubbing.
                delay(MonthLoadDelayMillis)
            }
            viewModel.loadMonths(range)
        }
    }

    // Warm Coil's disk and memory caches for a few rows ahead in the scroll direction using the
    // exact same request size and cache key as AssetTile.
    LaunchedEffect(listState, itemOffset, apiBaseUrl, tileSize) {
        val inFlight = HashMap<String, Disposable>()
        var previousFirst = -1
        try {
            snapshotFlow {
                val visible = listState.layoutInfo.visibleItemsInfo
                val snapLayout = currentLayout
                val rowCount = snapLayout.rows.size
                if (visible.isEmpty() || rowCount == 0) {
                    null
                } else {
                    val first = (visible.first().index - itemOffset).coerceIn(0, rowCount - 1)
                    val last = (visible.last().index - itemOffset).coerceIn(0, rowCount - 1)
                    Triple(first, last, snapLayout)
                }
            }.distinctUntilChanged().collectLatest { snapshot ->
                if (snapshot == null) return@collectLatest
                val (first, last, snapLayout) = snapshot
                val scrollingUp = previousFirst != -1 && first < previousFirst
                val jumpedFar = previousFirst != -1 && abs(first - previousFirst) > 12
                previousFirst = first
                if (jumpedFar || listState.isScrollInProgress) {
                    delay(PrefetchDelayMillis)
                }
                val startRow = (first - if (scrollingUp) PrefetchAheadRows else PrefetchBehindRows).coerceAtLeast(0)
                val endRow = (last + if (scrollingUp) PrefetchBehindRows else PrefetchAheadRows)
                    .coerceAtMost(snapLayout.rows.lastIndex)
                val desired = HashSet<String>(PrefetchAheadRows * TimelineDefaults.Columns + TimelineDefaults.Columns)
                // Keep already-in-flight prefetches for rows that just scrolled into view; cancelling
                // them would abort the shared DeDupeConcurrentRequestStrategy network call.
                var keepInFlight: HashSet<String>? = null
                val memoryCache = imageLoader.memoryCache
                for (rowIndex in startRow..endRow) {
                    val isVisible = rowIndex in first..last
                    if (isVisible && inFlight.isEmpty()) continue
                    if (snapLayout.rowContentType(rowIndex) < 2) continue
                    if (snapLayout.months[snapLayout.monthAt(rowIndex)].assets == null) continue
                    val row = snapLayout.rows[rowIndex] as? TileRow ?: continue
                    val tiles = row.tiles
                    for (i in 0 until tiles.size) {
                        val asset = tiles[i].asset ?: continue
                        val url = thumbnailUrlFor(apiBaseUrl, asset.id, viewModel) ?: continue
                        if (memoryCache?.get(MemoryCache.Key(url)) != null) continue
                        if (isVisible) {
                            if (url in inFlight) {
                                (keepInFlight ?: HashSet<String>().also { keepInFlight = it }).add(url)
                            }
                        } else {
                            desired.add(url)
                        }
                    }
                }
                val iter = inFlight.entries.iterator()
                while (iter.hasNext()) {
                    val entry = iter.next()
                    if (entry.value.isDisposed || (entry.key !in desired && keepInFlight?.contains(entry.key) != true)) {
                        entry.value.dispose()
                        iter.remove()
                    }
                }
                for (url in desired) {
                    if (url in inFlight) continue
                    inFlight[url] = imageLoader.enqueue(buildThumbnailRequest(context, url, tileSize))
                }
            }
        } finally {
            for (disposable in inFlight.values) disposable.dispose()
            inFlight.clear()
        }
    }

    fun focusTile(position: AssetPosition) {
        scope.launch {
            val target = currentLayout.coerce(position)
            val index = itemOffset + (currentLayout.rowIndexOf(target) ?: return@launch)
            if (listState.layoutInfo.visibleItemsInfo.none { it.index == index }) {
                listState.scrollToItem(index)
            }
            // Re-check after scrolling in case a month finished loading and shifted row indices.
            val settled = currentLayout.coerce(target)
            val settledIndex = itemOffset + (currentLayout.rowIndexOf(settled) ?: return@launch)
            if (settledIndex != index || listState.layoutInfo.visibleItemsInfo.none { it.index == settledIndex }) {
                listState.scrollToItem(settledIndex)
            }
            val finalTarget = currentLayout.coerce(settled)
            if (currentLayout.rowIndexOf(finalTarget) != null) {
                pendingFocusKey = currentLayout.tileKey(finalTarget)
            }
        }
    }

    if (requestInitialFocus) {
        LaunchedEffect(Unit) {
            // Unless the grid was restored to somewhere further down.
            if (listState.firstVisibleItemIndex == 0 && currentLayout.assetCount > 0) {
                val first = currentLayout.coerce(AssetPosition(0, 0))
                if (currentLayout.rowIndexOf(first) != null) {
                    pendingFocusKey = currentLayout.tileKey(first)
                }
            }
        }
    }

    val hasHeader = header != null
    var hadHeader by remember { mutableStateOf(hasHeader) }
    var pendingFocusHeader by remember { mutableStateOf(false) }
    val headerFocusRequester = remember { FocusRequester() }

    // If a header (such as Memories) arrives asynchronously after the timeline is already anchored
    // at index 0, LazyColumn shifts the first month to index 1 and hides the header off-screen.
    // Reveal it immediately when the user is still at the top.
    LaunchedEffect(hasHeader) {
        if (hasHeader && !hadHeader && listState.firstVisibleItemIndex <= 1 && listState.firstVisibleItemScrollOffset == 0) {
            listState.scrollToItem(0)
        }
        hadHeader = hasHeader
    }

    val isScrolledDown by remember { derivedStateOf { listState.firstVisibleItemIndex > 0 } }
    // Back from deep in the timeline returns to the top, as on other TV apps.
    BackHandler(enabled = isScrolledDown && viewerPosition == null) {
        scope.launch {
            listState.scrollToItem(0)
            if (hasHeader) {
                // Focus the header at index 0 so firstVisibleItemIndex stays 0 and a second Back exits.
                pendingFocusHeader = true
            } else if (currentLayout.assetCount > 0) {
                val first = currentLayout.coerce(AssetPosition(0, 0))
                val firstRow = currentLayout.rowIndexOf(first)
                if (firstRow != null) {
                    if (listState.layoutInfo.visibleItemsInfo.none { it.index == itemOffset + firstRow }) {
                        listState.scrollToItem(itemOffset + firstRow)
                    }
                    pendingFocusKey = currentLayout.tileKey(first)
                }
            }
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .onSizeChanged { if (it.width > 0) containerWidthPx = it.width }
    ) {
        val defaultBringIntoViewSpec = LocalBringIntoViewSpec.current
        CompositionLocalProvider(LocalBringIntoViewSpec provides TvBringIntoViewSpec) {
            // A row of photos at a time: a lazy grid of single photos was too slow to scroll on TVs,
            // with the lazy layout's work for each item and, up to Android 9, a View behind each.
            LazyColumn(
                state = listState,
                cacheWindow = cacheWindow,
                contentPadding = PaddingValues(
                    start = TimelineDefaults.HorizontalPadding,
                    end = TimelineDefaults.ScrubberWidth,
                    bottom = TimelineDefaults.HorizontalPadding
                ),
                verticalArrangement = Arrangement.spacedBy(TimelineDefaults.TileSpacing),
                modifier = Modifier
                    .fillMaxSize()
                    .focusRequester(gridFocusRequester)
                    .focusRestorer()
            ) {
                if (header != null) {
                    item(key = HeaderKey, contentType = HeaderKey) {
                        if (pendingFocusHeader) {
                            LaunchedEffect(Unit) {
                                headerFocusRequester.tryRequestFocus()
                                pendingFocusHeader = false
                            }
                        }
                        Box(
                            modifier = Modifier
                                .focusRequester(headerFocusRequester)
                                .focusRestorer()
                        ) {
                            // Rows inside the header scroll the usual way.
                            CompositionLocalProvider(LocalBringIntoViewSpec provides defaultBringIntoViewSpec) {
                                header()
                            }
                        }
                    }
                }
                items(
                    count = layout.rows.size,
                    key = layout::rowKey,
                    contentType = layout::rowContentType
                ) { index ->
                    when (val row = layout.rows[index]) {
                        is TimelineItem.MonthHeader -> MonthHeader(row.yearMonth, dateFormats)
                        is TimelineItem.DayHeader -> DayHeader(row.date, today, dateFormats)
                        is TileRow -> TileRow {
                            // Positional slots (no per-tile key()) so LazyColumn recycles all
                            // AssetTile layout and modifier nodes in place when reusing a row.
                            val tiles = row.tiles
                            for (i in 0 until tiles.size) {
                                val tile = tiles[i]
                                AssetTile(
                                    asset = tile.asset,
                                    thumbnailUrl = tile.asset?.let { thumbnailUrlFor(apiBaseUrl, it.id, viewModel) },
                                    position = tile.position,
                                    tileSize = tileSize,
                                    context = context,
                                    imageLoader = imageLoader,
                                    placeholderColor = placeholderColor,
                                    pendingFocusRequester = if (pendingFocusKey == tile.key) pendingFocusRequester else null,
                                    onFocusRequested = onTileFocusRequested,
                                    onClick = openViewer,
                                    columnFocus = columnFocus,
                                    badges = badges,
                                    focusBorder = focusBorder
                                )
                            }
                        }
                    }
                }
            }
        }

        if (layout.months.size > 1) {
            GridScrubber(
                layout = layout,
                formats = dateFormats,
                listState = listState,
                itemOffset = itemOffset,
                onMonthPreview = { month ->
                    scope.launch { listState.scrollToItem(itemOffset + currentLayout.monthHeaderIndex(month)) }
                },
                onMonthSelected = { month -> focusTile(AssetPosition(month, 0)) },
                onReturn = { gridFocusRequester.tryRequestFocus() },
                modifier = Modifier
                    .align(Alignment.CenterEnd)
                    .fillMaxHeight()
            )
        }

        val currentMonthError by rememberUpdatedState(monthError)
        AnimatedVisibility(
            visible = monthError != null,
            enter = fadeIn(),
            exit = fadeOut(),
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .padding(horizontal = TimelineDefaults.HorizontalPadding, vertical = 16.dp)
        ) {
            var retryFocused by remember { mutableStateOf(false) }
            var displayedMonthError by remember { mutableStateOf(monthError) }
            if (monthError != null) displayedMonthError = monthError
            DisposableEffect(Unit) {
                onDispose {
                    if (retryFocused && currentMonthError == null) {
                        gridFocusRequester.tryRequestFocus()
                    }
                }
            }
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .background(MaterialTheme.colorScheme.errorContainer, RoundedCornerShape(8.dp))
                    .padding(start = 16.dp, end = 8.dp, top = 6.dp, bottom = 6.dp)
            ) {
                val reauthMonth = displayedMonthError?.isSessionExpired == true && onSignInAgain != null
                Text(
                    text = displayedMonthError?.message?.asString().orEmpty(),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onErrorContainer,
                    modifier = Modifier.weight(1f, fill = false)
                )
                Spacer(modifier = Modifier.width(12.dp))
                Button(
                    onClick = {
                        if (reauthMonth) {
                            onSignInAgain()
                        } else {
                            viewModel.retryFailedMonths()
                            gridFocusRequester.tryRequestFocus()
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
                        stringResource(if (reauthMonth) R.string.auth_sign_in_again else R.string.retry),
                        style = MaterialTheme.typography.labelMedium
                    )
                }
            }
        }
    }

    viewerPosition?.let { start ->
        val viewerPreferences by viewModel.viewerPreferences.collectAsStateWithLifecycle()
        val slideshowPreferences by viewModel.slideshowPreferences.collectAsStateWithLifecycle()
        AssetViewer(
            layout = layout,
            startPosition = start,
            formats = dateFormats,
            thumbnailUrl = viewModel::thumbnailUrl,
            previewUrl = viewModel::previewUrl,
            videoUrl = viewModel::videoUrl,
            createPlayer = viewModel::createVideoPlayer,
            onLoadMonth = { month -> viewModel.loadMonths(month..month) },
            onDismiss = { last ->
                viewerPosition = null
                focusTile(last)
            },
            fullsizeUrl = viewModel::fullsizeUrl,
            viewerPreferences = viewerPreferences,
            slideshowPreferences = slideshowPreferences,
            onUpdateSlideshowPreferences = viewModel::updateSlideshowPreferences,
            loadAssetInfo = viewModel::loadAssetInfo,
            loadStack = viewModel::loadStack
        )
    }
}

/** Connects the scrubber to the grid. Scroll position is read here so only the scrubber redraws. */
@Composable
private fun GridScrubber(
    layout: TimelineLayout,
    formats: TimelineDateFormats,
    listState: LazyListState,
    itemOffset: Int,
    onMonthPreview: (month: Int) -> Unit,
    onMonthSelected: (month: Int) -> Unit,
    onReturn: () -> Unit,
    modifier: Modifier = Modifier
) {
    val currentLayout by rememberUpdatedState(layout)
    val position = remember(listState, itemOffset) {
        derivedStateOf {
            val index = listState.firstVisibleItemIndex - itemOffset
            ScrubberPosition(currentLayout.monthAt(index), currentLayout.progressInMonth(index))
        }
    }
    TimelineScrubber(
        months = layout.months,
        monthTops = layout.monthTops,
        formats = formats,
        position = remember(position) { { position.value } },
        isScrolling = listState.isScrollInProgress,
        onMonthPreview = onMonthPreview,
        onMonthSelected = onMonthSelected,
        onReturn = onReturn,
        modifier = modifier
    )
}

@Composable
private fun MonthHeader(yearMonth: YearMonth, formats: TimelineDateFormats) {
    Text(
        text = formats.month(yearMonth),
        style = MaterialTheme.typography.headlineSmall,
        modifier = Modifier.padding(top = 24.dp, bottom = 4.dp)
    )
}

@Composable
private fun DayHeader(date: LocalDate, today: LocalDate, formats: TimelineDateFormats) {
    val text = when (date) {
        today -> stringResource(R.string.today)
        today.minusDays(1) -> stringResource(R.string.yesterday)
        else -> formats.day(date, today)
    }
    Text(
        text = text,
        style = MaterialTheme.typography.titleSmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(top = 8.dp, bottom = 2.dp)
    )
}

/**
 * A photo in the grid: a single layout node, with the thumbnail and badges drawn onto it. Built
 * from plain modifiers rather than a TV Material `Surface` or child composables, which are too
 * heavy for a grid this size: each row that scrolls in composes seven tiles, and every tile on
 * screen is placed again on each frame of scrolling.
 */
@Composable
private fun AssetTile(
    asset: TimelineAsset?,
    thumbnailUrl: String?,
    position: AssetPosition,
    tileSize: CoilSize,
    context: PlatformContext,
    imageLoader: ImageLoader,
    placeholderColor: Color,
    pendingFocusRequester: FocusRequester?,
    onFocusRequested: () -> Unit,
    onClick: (AssetPosition) -> Unit,
    columnFocus: ColumnFocus<AssetPosition>,
    badges: TileBadges,
    focusBorder: BorderStroke
) {
    if (pendingFocusRequester != null) {
        val currentOnFocusRequested by rememberUpdatedState(onFocusRequested)
        LaunchedEffect(pendingFocusRequester, position) {
            pendingFocusRequester.requestFocusWithRetry()
            currentOnFocusRequested()
        }
    }

    val content = if (asset == null) {
        Modifier
    } else {
        val description = badges.contentDescriptionFor(asset)
        val thumbnail = rememberThumbnailPainter(asset, thumbnailUrl, tileSize, context, imageLoader)
        Modifier
            .paint(thumbnail, sizeToIntrinsics = false, contentScale = ContentScale.Crop)
            .assetBadges(asset, badges)
            .then(if (description == null) Modifier else Modifier.semantics { contentDescription = description })
    }
    Box(
        modifier = Modifier
            .focusIndication(focusedGrowth = TileFocusGrowth, border = focusBorder, shape = TimelineDefaults.TileShape)
            .then(if (pendingFocusRequester != null) Modifier.focusRequester(pendingFocusRequester) else Modifier)
            .columnFocus(position, columnFocus)
            .clickable(interactionSource = null, indication = null) { onClick(position) }
            .clipDrawing(TimelineDefaults.TileShape)
            .background(placeholderColor)
            .then(content)
    )
}

/** [asset]'s thumbnail, over its blurry placeholder until it loads. */
@Composable
private fun rememberThumbnailPainter(
    asset: TimelineAsset,
    thumbnailUrl: String?,
    tileSize: CoilSize,
    context: PlatformContext,
    imageLoader: ImageLoader
): Painter {
    val request = remember(thumbnailUrl, tileSize, context) {
        buildThumbnailRequest(context, thumbnailUrl, tileSize)
    }
    val cachedInMemory = remember(thumbnailUrl, imageLoader) {
        thumbnailUrl != null && imageLoader.memoryCache?.get(MemoryCache.Key(thumbnailUrl)) != null
    }
    val placeholder = if (cachedInMemory) null else rememberThumbHashPlaceholder(asset.thumbhash)
    val onSuccess: ((coil3.compose.AsyncImagePainter.State.Success) -> Unit)? = remember(placeholder) {
        placeholder?.let { { _ -> it.cancel() } }
    }
    return rememberAsyncImagePainter(
        model = request,
        imageLoader = imageLoader,
        placeholder = placeholder?.painter,
        onSuccess = onSuccess,
        contentScale = ContentScale.Crop
    )
}

private fun thumbnailUrlFor(apiBaseUrl: String, assetId: String, viewModel: TimelineViewModel): String? =
    if (apiBaseUrl.isNotEmpty()) "$apiBaseUrl/assets/$assetId/thumbnail?size=thumbnail" else viewModel.thumbnailUrl(assetId)

private fun buildThumbnailRequest(context: PlatformContext, thumbnailUrl: String?, tileSize: CoilSize): ImageRequest =
    // Explicit fixed size avoids waiting a full layout pass via ConstraintsSizeResolver, an
    // explicit cache key lets the viewer reuse this thumbnail while its preview loads, and
    // disabling crossfade avoids redrawing dozens of alpha-blended tiles each frame while scrolling.
    ImageRequest.Builder(context)
        .data(thumbnailUrl)
        .memoryCacheKey(thumbnailUrl)
        .size(tileSize)
        .scale(Scale.FILL)
        .precision(Precision.INEXACT)
        .crossfade(false)
        .build()

/**
 * Lays tiles out side by side in [TimelineDefaults.Columns] equal columns, sharing the width out as
 * a grid does, so a short row lines up with full ones.
 */
@Composable
private fun TileRow(content: @Composable () -> Unit) {
    Layout(content = content, measurePolicy = TileRowMeasurePolicy)
}

private val TileRowMeasurePolicy = MeasurePolicy { measurables, constraints ->
    val columns = TimelineDefaults.Columns
    val spacing = TimelineDefaults.TileSpacing.roundToPx()
    // Any pixels left over go to the first columns, one each, as in LazyVerticalGrid.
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

/** e.g. 0:07, 12:34 or 1:02:03. */
internal fun formatDuration(duration: Duration): String = duration.toComponents { hours, minutes, seconds, _ ->
    buildString(8) {
        if (hours > 0) {
            append(hours)
            append(':')
            if (minutes < 10) append('0')
        }
        append(minutes)
        append(':')
        if (seconds < 10) append('0')
        append(seconds)
    }
}

private const val HeaderKey = "header"
private const val MonthLoadDelayMillis = 150L
private const val PrefetchDelayMillis = 80L
private const val PrefetchAheadRows = 4
private const val PrefetchBehindRows = 1
private val CacheWindowAhead = 280.dp
private val CacheWindowBehind = 140.dp

private val TileFocusBorderWidth = 3.dp
// Grows into the gap around the tile, leaving about 1dp between its outline and the next tile.
private val TileFocusGrowth = TimelineDefaults.TileSpacing - TileFocusBorderWidth / 2 - 1.dp

internal object TimelineDefaults {
    const val Columns = 7
    val HorizontalPadding = 48.dp
    val ScrubberWidth = 72.dp
    val TileSpacing = 6.dp
    val TileShape = RoundedCornerShape(4.dp)
}
