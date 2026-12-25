package com.jagapathi.immichtv.ui.albums

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.basicMarquee
import androidx.compose.foundation.gestures.LocalBringIntoViewSpec
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.layout.LazyLayoutCacheWindow
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.focusRestorer
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.tv.material3.Border
import androidx.tv.material3.ClickableSurfaceBorder
import androidx.tv.material3.ClickableSurfaceColors
import androidx.tv.material3.ClickableSurfaceDefaults
import androidx.tv.material3.ClickableSurfaceScale
import androidx.tv.material3.ClickableSurfaceShape
import androidx.tv.material3.Icon
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Surface
import androidx.tv.material3.Text
import coil3.compose.AsyncImage
import coil3.compose.LocalPlatformContext
import coil3.request.ImageRequest
import coil3.size.Precision
import coil3.size.Scale
import coil3.size.Size as CoilSize
import com.jagapathi.immichtv.R
import com.jagapathi.immichtv.ui.components.ColumnFocus
import com.jagapathi.immichtv.ui.components.ErrorMessage
import com.jagapathi.immichtv.ui.components.asString
import com.jagapathi.immichtv.ui.components.itemCount
import com.jagapathi.immichtv.ui.components.TvBringIntoViewSpec
import com.jagapathi.immichtv.ui.components.columnFocus
import com.jagapathi.immichtv.ui.components.requestFocusWithRetry
import com.jagapathi.immichtv.ui.components.tryRequestFocus
import kotlinx.coroutines.flow.first

/**
 * The Albums tab: the user's albums and those shared with them, grouped by the year of their
 * newest photo. [focusAlbumId] is an album to focus once it's on screen, e.g. the one just closed;
 * [onAlbumFocused] reports that it has been.
 */
@Composable
fun AlbumsScreen(
    onAlbumClick: (albumId: String) -> Unit,
    focusAlbumId: String?,
    onAlbumFocused: () -> Unit,
    modifier: Modifier = Modifier,
    refreshTick: Int = 0,
    onRefreshingChange: (Boolean) -> Unit = {},
    onSignInAgain: (() -> Unit)? = null,
    viewModel: AlbumsViewModel = hiltViewModel()
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val isRefreshing by viewModel.isRefreshing.collectAsStateWithLifecycle()
    val currentOnRefreshingChange by rememberUpdatedState(onRefreshingChange)
    var handledRefreshTick by remember { mutableIntStateOf(refreshTick) }
    var contentHasFocus by remember { mutableStateOf(false) }
    var lastStateKey by remember { mutableStateOf<Any?>(null) }
    var pendingRefocusAfterLoad by remember { mutableStateOf(false) }
    var refocusContent by remember { mutableStateOf(false) }
    val stateKey: Any = when (val current = state) {
        is AlbumsUiState.Ready -> "ready"
        is AlbumsUiState.Error -> "error:${current.isSessionExpired}"
        AlbumsUiState.Loading -> "loading"
    }
    if (stateKey != lastStateKey) {
        if (state is AlbumsUiState.Loading) {
            pendingRefocusAfterLoad = pendingRefocusAfterLoad || contentHasFocus
            refocusContent = false
        } else {
            refocusContent = lastStateKey != null && (contentHasFocus || pendingRefocusAfterLoad)
            pendingRefocusAfterLoad = false
        }
        lastStateKey = stateKey
    }

    LaunchedEffect(isRefreshing) { currentOnRefreshingChange(isRefreshing) }
    DisposableEffect(Unit) { onDispose { currentOnRefreshingChange(false) } }
    LaunchedEffect(refreshTick) {
        if (refreshTick != handledRefreshTick) {
            handledRefreshTick = refreshTick
            viewModel.refresh()
        }
    }
    LifecycleEventEffect(Lifecycle.Event.ON_START) { viewModel.refreshIfStale() }

    Box(
        modifier = modifier
            .fillMaxSize()
            .onFocusChanged { contentHasFocus = it.hasFocus },
        contentAlignment = Alignment.Center
    ) {
        when (val current = state) {
            AlbumsUiState.Loading -> CircularProgressIndicator()
            is AlbumsUiState.Error -> {
                val reauth = current.isSessionExpired && onSignInAgain != null
                ErrorMessage(
                    message = current.message.asString(),
                    actionLabel = stringResource(if (reauth) R.string.auth_sign_in_again else R.string.retry),
                    onAction = if (reauth) onSignInAgain else viewModel::retry,
                    requestFocus = refocusContent
                )
            }
            is AlbumsUiState.Ready -> if (current.groups.isEmpty()) {
                Text(
                    text = stringResource(R.string.albums_empty),
                    style = MaterialTheme.typography.bodyLarge,
                    textAlign = TextAlign.Center
                )
            } else {
                val initialAlbumId = if (focusAlbumId == null && refocusContent) {
                    current.groups.firstOrNull()?.albums?.firstOrNull()?.id
                } else {
                    null
                }
                AlbumsGrid(
                    groups = current.groups,
                    focusAlbumId = focusAlbumId ?: initialAlbumId,
                    onAlbumFocused = {
                        if (focusAlbumId != null) onAlbumFocused()
                        refocusContent = false
                    },
                    onAlbumClick = onAlbumClick
                )
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun AlbumsGrid(
    groups: List<AlbumGroup>,
    focusAlbumId: String?,
    onAlbumFocused: () -> Unit,
    onAlbumClick: (albumId: String) -> Unit
) {
    val cacheWindow = remember { LazyLayoutCacheWindow(ahead = 280.dp, behind = 140.dp) }
    val gridState = rememberLazyGridState()
    val currentOnAlbumFocused by rememberUpdatedState(onAlbumFocused)
    val rows by rememberUpdatedState(remember(groups) { albumRows(groups, AlbumsDefaults.Columns) })
    val columnFocus = remember { ColumnFocus(isScrolling = { gridState.isScrollInProgress }) { rows } }
    val density = LocalDensity.current
    val windowWidthPx = LocalWindowInfo.current.containerSize.width
    val coverSize = remember(windowWidthPx, density) {
        val available = with(density) {
            windowWidthPx - AlbumsDefaults.HorizontalPadding.roundToPx() * 2 -
                AlbumsDefaults.CardSpacing.roundToPx() * (AlbumsDefaults.Columns - 1)
        }
        val px = (available / AlbumsDefaults.Columns).coerceAtLeast(1)
        CoilSize(px, px)
    }
    val cardShape = ClickableSurfaceDefaults.shape(AlbumsDefaults.CoverShape)
    val cardScale = ClickableSurfaceDefaults.scale(focusedScale = 1.05f)
    val onSurface = MaterialTheme.colorScheme.onSurface
    val surfaceVariant = MaterialTheme.colorScheme.surfaceVariant
    val cardBorder = ClickableSurfaceDefaults.border(
        focusedBorder = remember(onSurface) { Border(BorderStroke(3.dp, onSurface), shape = AlbumsDefaults.CoverShape) }
    )
    val cardColors = ClickableSurfaceDefaults.colors(
        containerColor = surfaceVariant,
        focusedContainerColor = surfaceVariant
    )

    // Wait until the card is actually in the viewport before requesting focus so off-screen items
    // precomposed by LazyLayoutCacheWindow don't fail and prematurely clear focusAlbumId.
    var readyFocusAlbumId by remember(focusAlbumId) { mutableStateOf<String?>(null) }
    LaunchedEffect(focusAlbumId, groups) {
        if (focusAlbumId == null) return@LaunchedEffect
        val index = gridIndexOf(groups, focusAlbumId)
        if (index == null) {
            // It's gone from the list, so there's nothing to focus.
            currentOnAlbumFocused()
            return@LaunchedEffect
        }
        val visible = snapshotFlow { gridState.layoutInfo.visibleItemsInfo }.first { it.isNotEmpty() }
        if (visible.none { it.index == index }) gridState.scrollToItem(index)
        readyFocusAlbumId = focusAlbumId
    }

    CompositionLocalProvider(LocalBringIntoViewSpec provides TvBringIntoViewSpec) {
        LazyVerticalGrid(
            columns = GridCells.Fixed(AlbumsDefaults.Columns),
            state = gridState,
            cacheWindow = cacheWindow,
            contentPadding = PaddingValues(
                start = AlbumsDefaults.HorizontalPadding,
                end = AlbumsDefaults.HorizontalPadding,
                bottom = AlbumsDefaults.HorizontalPadding
            ),
            horizontalArrangement = Arrangement.spacedBy(AlbumsDefaults.CardSpacing),
            verticalArrangement = Arrangement.spacedBy(AlbumsDefaults.CardSpacing),
            modifier = Modifier
                .fillMaxSize()
                .focusRestorer()
        ) {
            for (group in groups) {
                item(key = "year:${group.year}", span = { GridItemSpan(maxLineSpan) }, contentType = "year") {
                    YearHeader(group.year)
                }
                items(items = group.albums, key = { it.id }, contentType = { "album" }) { album ->
                    AlbumCard(
                        album = album,
                        coverSize = coverSize,
                        cardShape = cardShape,
                        cardScale = cardScale,
                        cardBorder = cardBorder,
                        cardColors = cardColors,
                        requestFocus = album.id == readyFocusAlbumId,
                        onFocusRequested = onAlbumFocused,
                        onClick = { onAlbumClick(album.id) },
                        columnFocus = columnFocus
                    )
                }
            }
        }
    }
}

/** Where the album with [albumId] is in the grid, counting year headers, or null if it isn't. */
private fun gridIndexOf(groups: List<AlbumGroup>, albumId: String): Int? {
    var index = 0
    for (group in groups) {
        index++ // The year header.
        val inGroup = group.albums.indexOfFirst { it.id == albumId }
        if (inGroup >= 0) return index + inGroup
        index += group.albums.size
    }
    return null
}

@Composable
private fun YearHeader(year: Int?) {
    Text(
        text = year?.toString() ?: stringResource(R.string.albums_empty_group),
        style = MaterialTheme.typography.headlineSmall,
        modifier = Modifier.padding(top = 16.dp)
    )
}

@Composable
private fun AlbumCard(
    album: AlbumUi,
    coverSize: CoilSize,
    cardShape: ClickableSurfaceShape,
    cardScale: ClickableSurfaceScale,
    cardBorder: ClickableSurfaceBorder,
    cardColors: ClickableSurfaceColors,
    requestFocus: Boolean,
    onFocusRequested: () -> Unit,
    onClick: () -> Unit,
    columnFocus: ColumnFocus<String>
) {
    val focusRequester = if (requestFocus) remember { FocusRequester() } else null
    val interactionSource = remember { MutableInteractionSource() }
    val isFocused by interactionSource.collectIsFocusedAsState()

    if (focusRequester != null) {
        val currentOnFocusRequested by rememberUpdatedState(onFocusRequested)
        LaunchedEffect(focusRequester, album.id) {
            focusRequester.requestFocusWithRetry()
            currentOnFocusRequested()
        }
    }

    // Drawn over its neighbours while enlarged by focus.
    Column(modifier = Modifier.zIndex(if (isFocused) 1f else 0f)) {
        Surface(
            onClick = onClick,
            interactionSource = interactionSource,
            shape = cardShape,
            scale = cardScale,
            border = cardBorder,
            colors = cardColors,
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(1f)
                .then(if (focusRequester != null) Modifier.focusRequester(focusRequester) else Modifier)
                .columnFocus(album.id, columnFocus)
        ) {
            if (album.coverUrl != null) {
                val context = LocalPlatformContext.current
                val request = remember(album.coverUrl, coverSize, context) {
                    ImageRequest.Builder(context)
                        .data(album.coverUrl)
                        .memoryCacheKey(album.coverUrl)
                        .size(coverSize)
                        .scale(Scale.FILL)
                        .precision(Precision.INEXACT)
                        .build()
                }
                AsyncImage(
                    model = request,
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize()
                )
            } else {
                Icon(
                    painter = painterResource(R.drawable.ic_photo_album),
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier
                        .align(Alignment.Center)
                        .size(48.dp)
                )
            }
        }
        Spacer(modifier = Modifier.height(10.dp))
        Text(
            text = album.name,
            style = MaterialTheme.typography.titleSmall,
            maxLines = 1,
            // Long names scroll into view while focused.
            overflow = if (isFocused) TextOverflow.Clip else TextOverflow.Ellipsis,
            modifier = if (isFocused) Modifier.basicMarquee() else Modifier
        )
        for (line in listOfNotNull(itemCount(album.assetCount), sharingLabel(album))) {
            Text(
                text = line,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

internal object AlbumsDefaults {
    const val Columns = 5
    val HorizontalPadding = 48.dp
    val CardSpacing = 24.dp
    val CoverShape = RoundedCornerShape(8.dp)
}
