package com.jagapathi.immichtv.ui.timeline

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.jagapathi.immichtv.model.TimelineQuery
import java.time.LocalDate

/**
 * The Home tab: the user's photo library timeline with a horizontal Memories row in its header
 * whenever the server returns memories for today.
 */
@Composable
fun HomeTimelineScreen(
    refreshTick: Int,
    onRefreshingChange: (Boolean) -> Unit,
    onSignInAgain: () -> Unit,
    modifier: Modifier = Modifier,
    memoriesViewModel: MemoriesViewModel = hiltViewModel(),
    timelineViewModel: TimelineViewModel? = null
) {
    val memoriesState by memoriesViewModel.state.collectAsStateWithLifecycle()
    var handledRefreshTick by remember { mutableIntStateOf(refreshTick) }
    var activeMemory by remember { mutableStateOf<MemoryUi?>(null) }
    var refocusMemoryId by remember { mutableStateOf<String?>(null) }
    var today by remember { mutableStateOf(LocalDate.now()) }
    val dateFormats = rememberTimelineDateFormats()

    LaunchedEffect(refreshTick) {
        if (refreshTick != handledRefreshTick) {
            handledRefreshTick = refreshTick
            memoriesViewModel.refresh()
        }
    }
    LifecycleEventEffect(Lifecycle.Event.ON_START) {
        today = LocalDate.now()
        if (activeMemory == null) memoriesViewModel.refreshIfStale()
    }

    val memoriesHeader: (@Composable () -> Unit)? = if (memoriesState.memories.isNotEmpty()) {
        {
            MemoriesRow(
                memories = memoriesState.memories,
                today = today,
                coverUrl = memoriesViewModel::previewUrl,
                focusMemoryId = refocusMemoryId,
                onMemoryFocused = { refocusMemoryId = null },
                onMemoryClick = { memory -> activeMemory = memory }
            )
        }
    } else {
        null
    }

    PhotoTimeline(
        query = TimelineQuery.Library,
        modifier = modifier,
        refreshTick = refreshTick,
        onRefreshingChange = onRefreshingChange,
        onSignInAgain = onSignInAgain,
        suppressAutoRefresh = activeMemory != null,
        header = memoriesHeader,
        viewModel = timelineViewModel
    )

    activeMemory?.let { memory ->
        val viewerLayout = remember(memory) { memory.toViewerLayout() }
        val viewerPreferences by memoriesViewModel.viewerPreferences.collectAsStateWithLifecycle()
        val slideshowPreferences by memoriesViewModel.slideshowPreferences.collectAsStateWithLifecycle()
        AssetViewer(
            layout = viewerLayout,
            startPosition = AssetPosition(0, 0),
            formats = dateFormats,
            thumbnailUrl = memoriesViewModel::thumbnailUrl,
            previewUrl = memoriesViewModel::previewUrl,
            videoUrl = memoriesViewModel::videoUrl,
            createPlayer = memoriesViewModel::createVideoPlayer,
            onLoadMonth = {},
            onDismiss = {
                val closedId = memory.id
                activeMemory = null
                refocusMemoryId = closedId
            },
            fullsizeUrl = memoriesViewModel::fullsizeUrl,
            viewerPreferences = viewerPreferences,
            slideshowPreferences = slideshowPreferences,
            onUpdateSlideshowPreferences = memoriesViewModel::updateSlideshowPreferences,
            loadAssetInfo = memoriesViewModel::loadAssetInfo,
            loadStack = memoriesViewModel::loadStack
        )
    }
}
