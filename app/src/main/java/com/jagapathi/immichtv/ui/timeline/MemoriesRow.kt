package com.jagapathi.immichtv.ui.timeline

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.basicMarquee
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.focusRestorer
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import androidx.tv.material3.Border
import androidx.tv.material3.ClickableSurfaceDefaults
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
import com.jagapathi.immichtv.ui.components.itemCount
import com.jagapathi.immichtv.ui.components.tryRequestFocus
import kotlinx.coroutines.flow.first
import java.time.LocalDate

/**
 * Horizontal row of memory cards displayed in the Home timeline's header slot.
 * Selecting a card opens it in [AssetViewer]; returning from the viewer restores focus to [focusMemoryId].
 */
@Composable
internal fun MemoriesRow(
    memories: List<MemoryUi>,
    today: LocalDate,
    coverUrl: (assetId: String) -> String?,
    focusMemoryId: String?,
    onMemoryFocused: () -> Unit,
    onMemoryClick: (MemoryUi) -> Unit,
    modifier: Modifier = Modifier
) {
    if (memories.isEmpty()) return

    val density = LocalDensity.current
    val coverSize = remember(density) {
        with(density) { CoilSize(MemoryCardWidth.roundToPx(), MemoryCardHeight.roundToPx()) }
    }
    val cardShape = ClickableSurfaceDefaults.shape(MemoryCardShape)
    val cardScale = ClickableSurfaceDefaults.scale(focusedScale = 1.05f)
    val onSurface = MaterialTheme.colorScheme.onSurface
    val surfaceVariant = MaterialTheme.colorScheme.surfaceVariant
    val cardBorder = ClickableSurfaceDefaults.border(
        focusedBorder = remember(onSurface) { Border(BorderStroke(3.dp, onSurface), shape = MemoryCardShape) }
    )
    val cardColors = ClickableSurfaceDefaults.colors(
        containerColor = surfaceVariant,
        focusedContainerColor = surfaceVariant
    )

    val rowState = rememberLazyListState()
    val currentOnMemoryFocused by rememberUpdatedState(onMemoryFocused)
    var readyFocusMemoryId by remember(focusMemoryId) { mutableStateOf<String?>(null) }
    LaunchedEffect(focusMemoryId, memories) {
        if (focusMemoryId == null) return@LaunchedEffect
        val index = memories.indexOfFirst { it.id == focusMemoryId }
        if (index < 0) {
            currentOnMemoryFocused()
            return@LaunchedEffect
        }
        val visible = snapshotFlow { rowState.layoutInfo.visibleItemsInfo }.first { it.isNotEmpty() }
        if (visible.none { it.index == index }) {
            rowState.scrollToItem(index)
        }
        readyFocusMemoryId = focusMemoryId
    }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(top = 8.dp, bottom = 12.dp)
    ) {
        Text(
            text = stringResource(R.string.memories_title),
            style = MaterialTheme.typography.headlineSmall,
            modifier = Modifier.padding(bottom = 12.dp)
        )
        LazyRow(
            state = rowState,
            horizontalArrangement = Arrangement.spacedBy(MemoryCardSpacing),
            contentPadding = PaddingValues(vertical = 8.dp),
            modifier = Modifier
                .fillMaxWidth()
                .focusGroup()
                .focusRestorer()
        ) {
            items(items = memories, key = { it.id }, contentType = { "memory" }) { memory ->
                MemoryCard(
                    memory = memory,
                    today = today,
                    coverUrl = coverUrl(memory.coverAssetId),
                    coverSize = coverSize,
                    cardShape = cardShape,
                    cardScale = cardScale,
                    cardBorder = cardBorder,
                    cardColors = cardColors,
                    requestFocus = memory.id == readyFocusMemoryId,
                    onFocusRequested = onMemoryFocused,
                    onClick = { onMemoryClick(memory) }
                )
            }
        }
    }
}

@Composable
private fun MemoryCard(
    memory: MemoryUi,
    today: LocalDate,
    coverUrl: String?,
    coverSize: CoilSize,
    cardShape: androidx.tv.material3.ClickableSurfaceShape,
    cardScale: androidx.tv.material3.ClickableSurfaceScale,
    cardBorder: androidx.tv.material3.ClickableSurfaceBorder,
    cardColors: androidx.tv.material3.ClickableSurfaceColors,
    requestFocus: Boolean,
    onFocusRequested: () -> Unit,
    onClick: () -> Unit
) {
    val focusRequester = if (requestFocus) remember { FocusRequester() } else null
    val interactionSource = remember { MutableInteractionSource() }
    val isFocused by interactionSource.collectIsFocusedAsState()
    val currentOnFocusRequested by rememberUpdatedState(onFocusRequested)

    if (focusRequester != null) {
        LaunchedEffect(focusRequester, memory.id) {
            // Wait a frame if the viewer Dialog window is still detaching, then consume the request.
            if (!focusRequester.tryRequestFocus()) {
                withFrameNanos { }
                focusRequester.tryRequestFocus()
            }
            currentOnFocusRequested()
        }
    }

    val title = memoryTitle(memory, today)
    val yearLabel = memory.year?.toString()?.takeIf { it != title }
    val subtitle = listOfNotNull(yearLabel, itemCount(memory.assets.size)).joinToString(" · ")

    Surface(
        onClick = onClick,
        interactionSource = interactionSource,
        shape = cardShape,
        scale = cardScale,
        border = cardBorder,
        colors = cardColors,
        modifier = Modifier
            .width(MemoryCardWidth)
            .height(MemoryCardHeight)
            .zIndex(if (isFocused) 1f else 0f)
            .then(if (focusRequester != null) Modifier.focusRequester(focusRequester) else Modifier)
    ) {
        Box(modifier = Modifier.fillMaxSize()) {
            val context = LocalPlatformContext.current
            val placeholder = rememberThumbHashPlaceholder(memory.coverThumbhash)
            val request = remember(coverUrl, coverSize, context) {
                // Leave memoryCacheKey automatic (size-scoped) so this card's small decoded bitmap
                // never collides with AssetViewer's full-screen preview cache key.
                ImageRequest.Builder(context)
                    .data(coverUrl)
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
                modifier = Modifier
                    .fillMaxSize()
                    .drawWithContent {
                        drawContent()
                        drawRect(brush = MemoryCardScrim)
                    }
            )
            Column(
                modifier = Modifier
                    .align(Alignment.BottomStart)
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp, vertical = 12.dp)
            ) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleMedium,
                    color = Color.White,
                    maxLines = 1,
                    overflow = if (isFocused) TextOverflow.Clip else TextOverflow.Ellipsis,
                    modifier = if (isFocused) Modifier.basicMarquee() else Modifier
                )
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = Color.White.copy(alpha = 0.85f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

@Composable
private fun memoryTitle(memory: MemoryUi, today: LocalDate): String {
    if (memory.type.equals("birthday", ignoreCase = true) && !memory.personName.isNullOrBlank()) {
        return stringResource(R.string.memory_birthday_title, memory.personName)
    }
    val year = memory.year
    if (year != null) {
        val yearsAgo = today.year - year
        if (yearsAgo >= 1) {
            return pluralStringResource(R.plurals.memory_years_ago, yearsAgo, yearsAgo)
        }
        return year.toString()
    }
    return stringResource(R.string.memory_title_fallback)
}

private val MemoryCardWidth = 240.dp
private val MemoryCardHeight = 148.dp
private val MemoryCardSpacing = 18.dp
private val MemoryCardShape = RoundedCornerShape(12.dp)
private val MemoryCardScrim = Brush.verticalGradient(
    0.0f to Color.Transparent,
    0.45f to Color.Black.copy(alpha = 0.15f),
    1.0f to Color.Black.copy(alpha = 0.82f)
)
