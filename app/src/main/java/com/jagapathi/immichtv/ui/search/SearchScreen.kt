package com.jagapathi.immichtv.ui.search

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.speech.RecognizerIntent
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.basicMarquee
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.gestures.LocalBringIntoViewSpec
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.layout.LazyLayoutCacheWindow
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.focusRestorer
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.tv.material3.Border
import androidx.tv.material3.Button
import androidx.tv.material3.ClickableSurfaceBorder
import androidx.tv.material3.ClickableSurfaceColors
import androidx.tv.material3.ClickableSurfaceDefaults
import androidx.tv.material3.ClickableSurfaceScale
import androidx.tv.material3.ClickableSurfaceShape
import androidx.tv.material3.ExperimentalTvMaterial3Api
import androidx.tv.material3.Icon
import androidx.tv.material3.IconButton
import androidx.tv.material3.IconButtonDefaults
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
import com.jagapathi.immichtv.ui.components.TvBringIntoViewSpec
import com.jagapathi.immichtv.ui.components.TvTextField
import com.jagapathi.immichtv.ui.components.asString
import com.jagapathi.immichtv.ui.components.columnFocus
import com.jagapathi.immichtv.ui.components.itemCount
import com.jagapathi.immichtv.ui.components.requestFocusWithRetry
import com.jagapathi.immichtv.ui.components.tryRequestFocus
import com.jagapathi.immichtv.ui.timeline.AssetResultGrid
import com.jagapathi.immichtv.ui.timeline.rememberThumbHashPlaceholder
import kotlinx.coroutines.flow.first

/**
 * The Search & Places tab: a TV-friendly search bar (with voice search when the device has a
 * speech recognizer) above Smart Search results, or a Places grid (`GET /api/search/cities`) when
 * no search is active.
 */
@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
fun SearchScreen(
    onPlaceClick: (PlaceUi) -> Unit,
    focusPlaceId: String?,
    onPlaceFocused: () -> Unit,
    modifier: Modifier = Modifier,
    refreshTick: Int = 0,
    onRefreshingChange: (Boolean) -> Unit = {},
    onSignInAgain: (() -> Unit)? = null,
    viewModel: SearchViewModel = hiltViewModel()
) {
    val query by viewModel.query.collectAsStateWithLifecycle()
    val submittedQuery by viewModel.submittedQuery.collectAsStateWithLifecycle()
    val placesState by viewModel.placesState.collectAsStateWithLifecycle()
    val searchState by viewModel.searchState.collectAsStateWithLifecycle()
    val isRefreshing by viewModel.isRefreshing.collectAsStateWithLifecycle()
    val currentOnRefreshingChange by rememberUpdatedState(onRefreshingChange)
    var handledRefreshTick by remember { mutableIntStateOf(refreshTick) }
    var isViewerOpen by remember { mutableStateOf(false) }

    // Track focus strictly within the content area below SearchBarRow so a Places error never
    // steals focus while the user is typing in the search box.
    var contentHasFocus by remember { mutableStateOf(false) }
    var lastPlacesKey by remember { mutableStateOf<Any?>(null) }
    var pendingPlacesRefocus by remember { mutableStateOf(false) }
    var refocusPlacesContent by remember { mutableStateOf(false) }
    val placesKey: Any = when (val current = placesState) {
        is PlacesUiState.Ready -> "ready"
        is PlacesUiState.Error -> "error:${current.isSessionExpired}"
        PlacesUiState.Loading -> "loading"
    }
    if (placesKey != lastPlacesKey) {
        val hadFocusInPlaces = contentHasFocus && submittedQuery == null
        if (placesState is PlacesUiState.Loading) {
            pendingPlacesRefocus = pendingPlacesRefocus || hadFocusInPlaces
            refocusPlacesContent = false
        } else {
            refocusPlacesContent = lastPlacesKey != null &&
                submittedQuery == null &&
                (hadFocusInPlaces || pendingPlacesRefocus)
            pendingPlacesRefocus = false
        }
        lastPlacesKey = placesKey
    }

    var lastSearchKey by remember { mutableStateOf<Any?>(null) }
    var pendingSearchRefocus by remember { mutableStateOf(false) }
    var refocusSearchContent by remember { mutableStateOf(false) }
    val searchKey: Any = when (val current = searchState) {
        SearchResultsUiState.Idle -> "idle"
        is SearchResultsUiState.Loading -> "loading:${current.searchId}:${current.query}"
        is SearchResultsUiState.Error -> "error:${current.searchId}:${current.query}:${current.isSessionExpired}"
        is SearchResultsUiState.Ready -> "ready:${current.searchId}:${current.query}:${current.assets.isEmpty()}"
    }
    if (searchKey != lastSearchKey) {
        // Carry focus intention across Error -> Loading -> Ready/Error so clicking Retry never
        // drops TV focus, then reset pendingSearchRefocus so later searches from SearchBarRow
        // or TopBar Refresh never steal focus.
        val hadFocusInResults = contentHasFocus && submittedQuery != null
        when (searchState) {
            SearchResultsUiState.Idle -> {
                pendingSearchRefocus = false
                refocusSearchContent = false
            }
            is SearchResultsUiState.Loading -> {
                pendingSearchRefocus = pendingSearchRefocus || hadFocusInResults
                refocusSearchContent = false
            }
            is SearchResultsUiState.Error, is SearchResultsUiState.Ready -> {
                refocusSearchContent = lastSearchKey != null && (hadFocusInResults || pendingSearchRefocus)
                pendingSearchRefocus = false
            }
        }
        lastSearchKey = searchKey
    }

    val context = LocalContext.current
    val voiceAvailable = remember(context) { isSpeechRecognitionAvailable(context) }
    val voicePrompt = stringResource(R.string.search_voice_prompt)
    val searchFieldFocusRequester = remember { FocusRequester() }

    val voiceLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == Activity.RESULT_OK) {
            val spoken = result.data
                ?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)
                ?.firstOrNull { it.isNotBlank() }
                ?.trim()
            if (!spoken.isNullOrEmpty()) {
                viewModel.submitSearch(spoken)
            }
        }
    }

    LaunchedEffect(isRefreshing) { currentOnRefreshingChange(isRefreshing) }
    DisposableEffect(Unit) { onDispose { currentOnRefreshingChange(false) } }
    LaunchedEffect(refreshTick) {
        if (refreshTick != handledRefreshTick) {
            handledRefreshTick = refreshTick
            viewModel.refresh()
        }
    }
    LifecycleEventEffect(Lifecycle.Event.ON_START) {
        if (!isViewerOpen) viewModel.refreshPlacesIfStale()
    }

    BackHandler(enabled = submittedQuery != null && !isViewerOpen) {
        viewModel.clearSearch()
        searchFieldFocusRequester.tryRequestFocus()
    }

    Column(modifier = modifier.fillMaxSize()) {
        SearchBarRow(
            query = query,
            hasActiveSearch = submittedQuery != null,
            voiceAvailable = voiceAvailable,
            searchFieldFocusRequester = searchFieldFocusRequester,
            onQueryChange = viewModel::onQueryChange,
            onSubmit = { viewModel.submitSearch() },
            onClear = {
                searchFieldFocusRequester.tryRequestFocus()
                viewModel.clearSearch()
            },
            onVoiceClick = {
                val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                    putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                    putExtra(RecognizerIntent.EXTRA_PROMPT, voicePrompt)
                }
                try {
                    voiceLauncher.launch(intent)
                } catch (_: ActivityNotFoundException) {
                    // Ignore if speech recognizer was disabled after composition.
                } catch (_: SecurityException) {
                    // Ignore if an OEM speech recognizer restricts external launches.
                }
            }
        )

        Box(
            modifier = Modifier
                .fillMaxSize()
                .weight(1f)
                .onFocusChanged { contentHasFocus = it.hasFocus },
            contentAlignment = Alignment.Center
        ) {
            if (submittedQuery != null) {
                SearchResultsContent(
                    state = searchState,
                    viewModel = viewModel,
                    requestFocus = refocusSearchContent,
                    onFocusEmptyFallback = { searchFieldFocusRequester.tryRequestFocus() },
                    onSignInAgain = onSignInAgain,
                    onViewerOpenChange = { isViewerOpen = it }
                )
            } else {
                when (val current = placesState) {
                    PlacesUiState.Loading -> CircularProgressIndicator()
                    is PlacesUiState.Error -> {
                        val reauth = current.isSessionExpired && onSignInAgain != null
                        ErrorMessage(
                            message = current.message.asString(),
                            actionLabel = stringResource(if (reauth) R.string.auth_sign_in_again else R.string.retry),
                            onAction = if (reauth) onSignInAgain else viewModel::retryPlaces,
                            requestFocus = refocusPlacesContent
                        )
                    }
                    is PlacesUiState.Ready -> if (current.places.isEmpty()) {
                        Text(
                            text = stringResource(R.string.places_empty),
                            style = MaterialTheme.typography.bodyLarge,
                            textAlign = TextAlign.Center,
                            modifier = Modifier.padding(horizontal = SearchDefaults.HorizontalPadding)
                        )
                    } else {
                        val initialPlaceId = if (focusPlaceId == null && refocusPlacesContent) {
                            current.places.firstOrNull()?.id
                        } else {
                            null
                        }
                        PlacesSection(
                            places = current.places,
                            focusPlaceId = focusPlaceId ?: initialPlaceId,
                            onPlaceFocused = {
                                if (focusPlaceId != null) onPlaceFocused()
                                refocusPlacesContent = false
                            },
                            onPlaceClick = onPlaceClick
                        )
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
private fun SearchBarRow(
    query: String,
    hasActiveSearch: Boolean,
    voiceAvailable: Boolean,
    searchFieldFocusRequester: FocusRequester,
    onQueryChange: (String) -> Unit,
    onSubmit: () -> Unit,
    onClear: () -> Unit,
    onVoiceClick: () -> Unit
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        modifier = Modifier
            .fillMaxWidth()
            .padding(
                start = SearchDefaults.HorizontalPadding,
                end = SearchDefaults.HorizontalPadding,
                top = 8.dp,
                bottom = 12.dp
            )
            .focusGroup()
    ) {
        if (voiceAvailable) {
            IconButton(
                onClick = onVoiceClick,
                modifier = Modifier.clip(CircleShape),
                colors = IconButtonDefaults.colors(
                    containerColor = MaterialTheme.colorScheme.surfaceVariant,
                    contentColor = MaterialTheme.colorScheme.onSurface,
                    focusedContainerColor = MaterialTheme.colorScheme.onSurface,
                    focusedContentColor = MaterialTheme.colorScheme.inverseOnSurface
                )
            ) {
                Icon(
                    painter = painterResource(R.drawable.ic_mic),
                    contentDescription = stringResource(R.string.search_voice),
                    modifier = Modifier.size(24.dp)
                )
            }
        }

        TvTextField(
            value = query,
            onValueChange = onQueryChange,
            label = stringResource(R.string.nav_search),
            placeholder = stringResource(R.string.search_placeholder),
            keyboardOptions = KeyboardOptions(
                autoCorrectEnabled = true,
                imeAction = ImeAction.Search
            ),
            hideKeyboardOnDone = true,
            onKeyboardAction = onSubmit,
            modifier = Modifier
                .weight(1f)
                .focusRequester(searchFieldFocusRequester)
        )

        Button(onClick = onSubmit) {
            Icon(
                painter = painterResource(R.drawable.ic_search),
                contentDescription = null,
                modifier = Modifier.size(18.dp)
            )
            Spacer(modifier = Modifier.width(8.dp))
            Text(stringResource(R.string.search_action))
        }

        if (query.isNotEmpty() || hasActiveSearch) {
            IconButton(
                onClick = onClear,
                modifier = Modifier.clip(CircleShape),
                colors = IconButtonDefaults.colors(
                    containerColor = MaterialTheme.colorScheme.surfaceVariant,
                    contentColor = MaterialTheme.colorScheme.onSurface,
                    focusedContainerColor = MaterialTheme.colorScheme.onSurface,
                    focusedContentColor = MaterialTheme.colorScheme.inverseOnSurface
                )
            ) {
                Icon(
                    painter = painterResource(R.drawable.ic_close),
                    contentDescription = stringResource(R.string.search_clear),
                    modifier = Modifier.size(22.dp)
                )
            }
        }
    }
}

@Composable
private fun SearchResultsContent(
    state: SearchResultsUiState,
    viewModel: SearchViewModel,
    requestFocus: Boolean,
    onFocusEmptyFallback: () -> Unit,
    onSignInAgain: (() -> Unit)?,
    onViewerOpenChange: (Boolean) -> Unit
) {
    when (state) {
        SearchResultsUiState.Idle -> Unit
        is SearchResultsUiState.Loading -> CircularProgressIndicator()
        is SearchResultsUiState.Error -> {
            val reauth = state.isSessionExpired && onSignInAgain != null
            ErrorMessage(
                message = state.message.asString(),
                actionLabel = stringResource(if (reauth) R.string.auth_sign_in_again else R.string.retry),
                onAction = if (reauth) onSignInAgain else ({ viewModel.submitSearch(state.query) }),
                requestFocus = requestFocus
            )
        }
        is SearchResultsUiState.Ready -> if (state.assets.isEmpty()) {
            if (requestFocus) {
                LaunchedEffect(state.searchId, state.query) { onFocusEmptyFallback() }
            }
            Text(
                text = stringResource(R.string.search_empty, state.query),
                style = MaterialTheme.typography.bodyLarge,
                textAlign = TextAlign.Center,
                modifier = Modifier.padding(horizontal = SearchDefaults.HorizontalPadding)
            )
        } else {
            Column(modifier = Modifier.fillMaxSize()) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = SearchDefaults.HorizontalPadding, vertical = 4.dp)
                ) {
                    Text(
                        text = stringResource(R.string.search_results_title, state.query),
                        style = MaterialTheme.typography.titleMedium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )
                    Spacer(modifier = Modifier.width(12.dp))
                    Text(
                        text = itemCount(state.assets.size, hasMore = state.hasMore),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                val viewerPreferences by viewModel.viewerPreferences.collectAsStateWithLifecycle()
                val slideshowPreferences by viewModel.slideshowPreferences.collectAsStateWithLifecycle()
                key(state.searchId) {
                    AssetResultGrid(
                        assets = state.assets,
                        apiBaseUrl = state.apiBaseUrl,
                        thumbnailUrl = viewModel::thumbnailUrl,
                        previewUrl = viewModel::previewUrl,
                        videoUrl = viewModel::videoUrl,
                        createPlayer = viewModel::createVideoPlayer,
                        hasMore = state.hasMore,
                        isLoadingMore = state.isLoadingMore,
                        loadMoreError = state.loadMoreError,
                        loadMoreSessionExpired = state.loadMoreSessionExpired,
                        onLoadMore = viewModel::loadMoreResults,
                        onSignInAgain = onSignInAgain,
                        requestInitialFocus = requestFocus,
                        onViewerOpenChange = onViewerOpenChange,
                        fullsizeUrl = viewModel::fullsizeUrl,
                        viewerPreferences = viewerPreferences,
                        slideshowPreferences = slideshowPreferences,
                        onUpdateSlideshowPreferences = viewModel::updateSlideshowPreferences,
                        loadAssetInfo = viewModel::loadAssetInfo,
                        loadStack = viewModel::loadStack,
                        modifier = Modifier.weight(1f)
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun PlacesSection(
    places: List<PlaceUi>,
    focusPlaceId: String?,
    onPlaceFocused: () -> Unit,
    onPlaceClick: (PlaceUi) -> Unit
) {
    val cacheWindow = remember { LazyLayoutCacheWindow(ahead = 280.dp, behind = 140.dp) }
    val gridState = rememberLazyGridState()
    val currentOnPlaceFocused by rememberUpdatedState(onPlaceFocused)
    val rows by rememberUpdatedState(remember(places) { placeRows(places, SearchDefaults.PlaceColumns) })
    val columnFocus = remember { ColumnFocus(isScrolling = { gridState.isScrollInProgress }) { rows } }
    val density = LocalDensity.current
    val windowWidthPx = LocalWindowInfo.current.containerSize.width
    val coverSize = remember(windowWidthPx, density) {
        val available = with(density) {
            windowWidthPx - SearchDefaults.HorizontalPadding.roundToPx() * 2 -
                SearchDefaults.CardSpacing.roundToPx() * (SearchDefaults.PlaceColumns - 1)
        }
        val px = (available / SearchDefaults.PlaceColumns).coerceAtLeast(1)
        CoilSize(px, px)
    }
    val cardShape = ClickableSurfaceDefaults.shape(SearchDefaults.CardShape)
    val cardScale = ClickableSurfaceDefaults.scale(focusedScale = 1.05f)
    val onSurface = MaterialTheme.colorScheme.onSurface
    val surfaceVariant = MaterialTheme.colorScheme.surfaceVariant
    val cardBorder = ClickableSurfaceDefaults.border(
        focusedBorder = remember(onSurface) { Border(BorderStroke(3.dp, onSurface), shape = SearchDefaults.CardShape) }
    )
    val cardColors = ClickableSurfaceDefaults.colors(
        containerColor = surfaceVariant,
        focusedContainerColor = surfaceVariant
    )

    var readyFocusPlaceId by remember(focusPlaceId) { mutableStateOf<String?>(null) }
    LaunchedEffect(focusPlaceId, places) {
        if (focusPlaceId == null) return@LaunchedEffect
        val index = places.indexOfFirst { it.id == focusPlaceId }
        if (index < 0) {
            currentOnPlaceFocused()
            return@LaunchedEffect
        }
        val visible = snapshotFlow { gridState.layoutInfo.visibleItemsInfo }.first { it.isNotEmpty() }
        if (visible.none { it.index == index }) gridState.scrollToItem(index)
        readyFocusPlaceId = focusPlaceId
    }

    Column(modifier = Modifier.fillMaxSize()) {
        Text(
            text = stringResource(R.string.places_title),
            style = MaterialTheme.typography.headlineSmall,
            modifier = Modifier.padding(
                start = SearchDefaults.HorizontalPadding,
                end = SearchDefaults.HorizontalPadding,
                top = 4.dp,
                bottom = 12.dp
            )
        )
        CompositionLocalProvider(LocalBringIntoViewSpec provides TvBringIntoViewSpec) {
            LazyVerticalGrid(
                columns = GridCells.Fixed(SearchDefaults.PlaceColumns),
                state = gridState,
                cacheWindow = cacheWindow,
                contentPadding = PaddingValues(
                    start = SearchDefaults.HorizontalPadding,
                    end = SearchDefaults.HorizontalPadding,
                    top = 4.dp,
                    bottom = SearchDefaults.HorizontalPadding
                ),
                horizontalArrangement = Arrangement.spacedBy(SearchDefaults.CardSpacing),
                verticalArrangement = Arrangement.spacedBy(SearchDefaults.CardSpacing),
                modifier = Modifier
                    .fillMaxSize()
                    .focusRestorer()
            ) {
                items(items = places, key = { it.id }, contentType = { "place" }) { place ->
                    PlaceCard(
                        place = place,
                        coverSize = coverSize,
                        cardShape = cardShape,
                        cardScale = cardScale,
                        cardBorder = cardBorder,
                        cardColors = cardColors,
                        requestFocus = place.id == readyFocusPlaceId,
                        onFocusRequested = onPlaceFocused,
                        onClick = { onPlaceClick(place) },
                        columnFocus = columnFocus
                    )
                }
            }
        }
    }
}

@Composable
private fun PlaceCard(
    place: PlaceUi,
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
        LaunchedEffect(focusRequester, place.id) {
            focusRequester.requestFocusWithRetry()
            currentOnFocusRequested()
        }
    }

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
                .columnFocus(place.id, columnFocus)
        ) {
            val context = LocalPlatformContext.current
            val placeholder = rememberThumbHashPlaceholder(place.coverThumbhash)
            val request = remember(place.coverUrl, coverSize, context) {
                ImageRequest.Builder(context)
                    .data(place.coverUrl)
                    .memoryCacheKey(place.coverUrl)
                    .size(coverSize)
                    .scale(Scale.FILL)
                    .precision(Precision.INEXACT)
                    .build()
            }
            AsyncImage(
                model = request,
                placeholder = placeholder?.painter,
                onSuccess = placeholder?.let { { _ -> it.cancel() } },
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize()
            )
        }
        Spacer(modifier = Modifier.height(10.dp))
        Text(
            text = place.city,
            style = MaterialTheme.typography.titleSmall,
            maxLines = 1,
            overflow = if (isFocused) TextOverflow.Clip else TextOverflow.Ellipsis,
            modifier = if (isFocused) Modifier.basicMarquee() else Modifier
        )
        place.subtitle?.let { subtitle ->
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

internal fun isSpeechRecognitionAvailable(context: Context): Boolean =
    Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).resolveActivity(context.packageManager) != null

private object SearchDefaults {
    const val PlaceColumns = 5
    val HorizontalPadding = 48.dp
    val CardSpacing = 24.dp
    val CardShape = RoundedCornerShape(8.dp)
}
