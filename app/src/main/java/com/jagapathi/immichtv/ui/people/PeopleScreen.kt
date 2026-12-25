package com.jagapathi.immichtv.ui.people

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
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.layout.LazyLayoutCacheWindow
import androidx.compose.foundation.shape.CircleShape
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
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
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
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Surface
import androidx.tv.material3.Text
import coil3.size.Size as CoilSize
import com.jagapathi.immichtv.R
import com.jagapathi.immichtv.ui.components.ErrorMessage
import com.jagapathi.immichtv.ui.components.TvBringIntoViewSpec
import com.jagapathi.immichtv.ui.components.asString
import com.jagapathi.immichtv.ui.components.requestFocusWithRetry
import com.jagapathi.immichtv.ui.components.tryRequestFocus
import kotlinx.coroutines.flow.first

/**
 * The People tab: the people named in Immich, favorites first. [focusPersonId] is a person to focus
 * once they're on screen, e.g. the one whose page was just closed; [onPersonFocused] reports that
 * they have been.
 */
@Composable
fun PeopleScreen(
    onPersonClick: (personId: String) -> Unit,
    focusPersonId: String?,
    onPersonFocused: () -> Unit,
    modifier: Modifier = Modifier,
    refreshTick: Int = 0,
    onRefreshingChange: (Boolean) -> Unit = {},
    onSignInAgain: (() -> Unit)? = null,
    viewModel: PeopleViewModel = hiltViewModel()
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
        is PeopleUiState.Ready -> "ready"
        is PeopleUiState.Error -> "error:${current.isSessionExpired}"
        PeopleUiState.Loading -> "loading"
    }
    if (stateKey != lastStateKey) {
        if (state is PeopleUiState.Loading) {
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
            PeopleUiState.Loading -> CircularProgressIndicator()
            is PeopleUiState.Error -> {
                val reauth = current.isSessionExpired && onSignInAgain != null
                ErrorMessage(
                    message = current.message.asString(),
                    actionLabel = stringResource(if (reauth) R.string.auth_sign_in_again else R.string.retry),
                    onAction = if (reauth) onSignInAgain else viewModel::retry,
                    requestFocus = refocusContent
                )
            }
            is PeopleUiState.Ready -> if (current.people.isEmpty()) {
                Text(
                    text = stringResource(R.string.people_empty),
                    style = MaterialTheme.typography.bodyLarge,
                    textAlign = TextAlign.Center
                )
            } else {
                val initialPersonId = if (focusPersonId == null && refocusContent) {
                    current.people.firstOrNull()?.id
                } else {
                    null
                }
                PeopleGrid(
                    people = current.people,
                    focusPersonId = focusPersonId ?: initialPersonId,
                    onPersonFocused = {
                        if (focusPersonId != null) onPersonFocused()
                        refocusContent = false
                    },
                    onPersonClick = onPersonClick
                )
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun PeopleGrid(
    people: List<PersonUi>,
    focusPersonId: String?,
    onPersonFocused: () -> Unit,
    onPersonClick: (personId: String) -> Unit
) {
    val cacheWindow = remember { LazyLayoutCacheWindow(ahead = 280.dp, behind = 140.dp) }
    val gridState = rememberLazyGridState()
    val currentOnPersonFocused by rememberUpdatedState(onPersonFocused)
    val density = LocalDensity.current
    val windowWidthPx = LocalWindowInfo.current.containerSize.width
    val avatarSize = remember(windowWidthPx, density) {
        val available = with(density) {
            windowWidthPx - PeopleDefaults.HorizontalPadding.roundToPx() * 2 -
                PeopleDefaults.CardSpacing.roundToPx() * (PeopleDefaults.Columns - 1)
        }
        val px = (available / PeopleDefaults.Columns).coerceAtLeast(1)
        CoilSize(px, px)
    }
    val cardShape = ClickableSurfaceDefaults.shape(CircleShape)
    val cardScale = ClickableSurfaceDefaults.scale(focusedScale = 1.05f)
    val onSurface = MaterialTheme.colorScheme.onSurface
    val surfaceVariant = MaterialTheme.colorScheme.surfaceVariant
    val cardBorder = ClickableSurfaceDefaults.border(
        focusedBorder = remember(onSurface) { Border(BorderStroke(3.dp, onSurface), shape = CircleShape) }
    )
    val cardColors = ClickableSurfaceDefaults.colors(
        containerColor = surfaceVariant,
        focusedContainerColor = surfaceVariant
    )

    // Wait until the face is actually in the viewport before requesting focus so off-screen items
    // precomposed by LazyLayoutCacheWindow don't fail and prematurely clear focusPersonId.
    var readyFocusPersonId by remember(focusPersonId) { mutableStateOf<String?>(null) }
    LaunchedEffect(focusPersonId, people) {
        if (focusPersonId == null) return@LaunchedEffect
        val index = people.indexOfFirst { it.id == focusPersonId }
        if (index < 0) {
            // They're gone from the list, so there's nothing to focus.
            currentOnPersonFocused()
            return@LaunchedEffect
        }
        val visible = snapshotFlow { gridState.layoutInfo.visibleItemsInfo }.first { it.isNotEmpty() }
        if (visible.none { it.index == index }) gridState.scrollToItem(index)
        readyFocusPersonId = focusPersonId
    }

    CompositionLocalProvider(LocalBringIntoViewSpec provides TvBringIntoViewSpec) {
        LazyVerticalGrid(
            columns = GridCells.Fixed(PeopleDefaults.Columns),
            state = gridState,
            cacheWindow = cacheWindow,
            contentPadding = PaddingValues(
                start = PeopleDefaults.HorizontalPadding,
                end = PeopleDefaults.HorizontalPadding,
                // Room for the first row to grow when focused.
                top = 16.dp,
                bottom = PeopleDefaults.HorizontalPadding
            ),
            horizontalArrangement = Arrangement.spacedBy(PeopleDefaults.CardSpacing),
            verticalArrangement = Arrangement.spacedBy(PeopleDefaults.CardSpacing),
            modifier = Modifier
                .fillMaxSize()
                .focusRestorer()
        ) {
            items(items = people, key = { it.id }, contentType = { "person" }) { person ->
                PersonCard(
                    person = person,
                    avatarSize = avatarSize,
                    cardShape = cardShape,
                    cardScale = cardScale,
                    cardBorder = cardBorder,
                    cardColors = cardColors,
                    requestFocus = person.id == readyFocusPersonId,
                    onFocusRequested = onPersonFocused,
                    onClick = { onPersonClick(person.id) }
                )
            }
        }
    }
}

@Composable
private fun PersonCard(
    person: PersonUi,
    avatarSize: CoilSize,
    cardShape: ClickableSurfaceShape,
    cardScale: ClickableSurfaceScale,
    cardBorder: ClickableSurfaceBorder,
    cardColors: ClickableSurfaceColors,
    requestFocus: Boolean,
    onFocusRequested: () -> Unit,
    onClick: () -> Unit
) {
    val focusRequester = if (requestFocus) remember { FocusRequester() } else null
    val interactionSource = remember { MutableInteractionSource() }
    val isFocused by interactionSource.collectIsFocusedAsState()

    if (focusRequester != null) {
        val currentOnFocusRequested by rememberUpdatedState(onFocusRequested)
        LaunchedEffect(focusRequester, person.id) {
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
        ) {
            PersonAvatar(person, imageSize = avatarSize)
        }
        Spacer(modifier = Modifier.height(10.dp))
        // Centred, including while a long name scrolls into view.
        Box(modifier = Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
            Text(
                text = person.name,
                style = MaterialTheme.typography.titleSmall,
                maxLines = 1,
                overflow = if (isFocused) TextOverflow.Clip else TextOverflow.Ellipsis,
                modifier = if (isFocused) Modifier.basicMarquee() else Modifier
            )
        }
    }
}

internal object PeopleDefaults {
    const val Columns = 6
    val HorizontalPadding = 48.dp
    val CardSpacing = 24.dp
}
