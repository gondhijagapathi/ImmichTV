package com.jagapathi.immichtv.ui.timeline

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.util.lerp
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import kotlinx.coroutines.delay
import kotlin.math.roundToInt

/** How far the grid is scrolled: into which month, and how far through it (0 to 1). */
internal data class ScrubberPosition(val month: Int, val progress: Float)

/**
 * The TV take on the Immich apps' draggable timeline scrollbar. A rail on the right shows where
 * the grid is, with a label for each year; each month gets space in proportion to its photos.
 *
 * Pressing right from the grid focuses the rail. Up and down then step through the months while
 * the grid follows ([onMonthPreview]), and OK or left jumps into the chosen month
 * ([onMonthSelected]), or goes back to the focused photo if no month was chosen ([onReturn]).
 */
@Composable
internal fun TimelineScrubber(
    months: List<TimelineMonth>,
    monthTops: FloatArray,
    formats: TimelineDateFormats,
    position: () -> ScrubberPosition,
    isScrolling: Boolean,
    onMonthPreview: (month: Int) -> Unit,
    onMonthSelected: (month: Int) -> Unit,
    onReturn: () -> Unit,
    modifier: Modifier = Modifier
) {
    var isFocused by remember { mutableStateOf(false) }
    var selectedMonth by remember { mutableIntStateOf(0) }
    var hasMoved by remember { mutableStateOf(false) }
    var containerHeightPx by remember { mutableIntStateOf(0) }

    fun monthTop(month: Int) = monthTops.getOrElse(month) { 1f }

    // Read inside layout/offset lambdas so scrolling moves the thumb without recomposing the rail.
    val thumbFraction: () -> Float = {
        if (isFocused) {
            monthTop(selectedMonth)
        } else {
            val current = position()
            val start = monthTop(current.month)
            start + (monthTop(current.month + 1) - start) * current.progress
        }
    }

    // Show the month name while scrolling, and for a moment after.
    var showLabelAfterScroll by remember { mutableStateOf(false) }
    LaunchedEffect(isScrolling) {
        if (isScrolling) {
            showLabelAfterScroll = true
        } else {
            delay(LabelLingerMillis)
            showLabelAfterScroll = false
        }
    }

    // While focused, the thumb grows into a handle in the text colour, and the track and year
    // labels brighten. Kept as a State read only in draw/layer lambdas so focusing never recomposes.
    val focusState = animateFloatAsState(if (isFocused) 1f else 0f, label = "ScrubberFocus")
    val focus = remember(focusState) { { focusState.value } }
    val colors = MaterialTheme.colorScheme
    val density = LocalDensity.current
    val verticalPaddingPx = with(density) { RailVerticalPadding.toPx() }
    val railHeightPx = (containerHeightPx - verticalPaddingPx * 2).coerceAtLeast(0f)

    Box(
        modifier = modifier
            .width(LabelAreaWidth + RailWidth)
            .onSizeChanged { containerHeightPx = it.height }
    ) {
        Box(
            modifier = Modifier
                .align(Alignment.CenterEnd)
                .width(RailWidth)
                .fillMaxHeight()
                .onFocusChanged { state ->
                    if (state.isFocused && !isFocused) {
                        selectedMonth = position().month
                        hasMoved = false
                    }
                    isFocused = state.isFocused
                }
                .onPreviewKeyEvent { event ->
                    val isSelectKey = event.key == Key.DirectionCenter || event.key == Key.Enter ||
                        event.key == Key.NumPadEnter
                    if (event.type == KeyEventType.KeyUp) {
                        // Act on release, so the tile that gets focus doesn't also see the key.
                        if (isSelectKey) {
                            if (hasMoved) onMonthSelected(selectedMonth) else onReturn()
                        }
                        return@onPreviewKeyEvent isSelectKey
                    }
                    if (event.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                    when (event.key) {
                        Key.DirectionUp -> {
                            // At the newest month, let focus move up to the navigation bar.
                            if (selectedMonth == 0) return@onPreviewKeyEvent false
                            selectedMonth--
                            hasMoved = true
                            onMonthPreview(selectedMonth)
                            true
                        }
                        Key.DirectionDown -> {
                            if (selectedMonth < months.lastIndex) {
                                selectedMonth++
                                hasMoved = true
                                onMonthPreview(selectedMonth)
                            }
                            true
                        }
                        // Compose's own focus search can't find the grid to the left, since the grid
                        // runs under the rail.
                        Key.DirectionLeft -> {
                            if (hasMoved) onMonthSelected(selectedMonth) else onReturn()
                            true
                        }
                        Key.DirectionRight -> true
                        else -> isSelectKey
                    }
                }
                .focusable()
        ) {
            if (railHeightPx > 0f) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(vertical = RailVerticalPadding)
                ) {
                    RailTrack(monthTops = monthTops, onSurface = colors.onSurface, focus = focus)
                    val primaryColor = colors.primary
                    val onSurfaceColor = colors.onSurface
                    Box(
                        modifier = Modifier
                            .offset {
                                IntOffset(
                                    x = 0,
                                    y = (railHeightPx * thumbFraction() - FocusedThumbHeight.toPx() / 2).roundToInt()
                                )
                            }
                            .padding(start = TrackX - FocusedThumbWidth / 2)
                            .size(FocusedThumbWidth, FocusedThumbHeight)
                            .drawBehind {
                                val f = focus()
                                val w = lerp(ThumbWidth.toPx(), FocusedThumbWidth.toPx(), f)
                                val h = lerp(ThumbHeight.toPx(), FocusedThumbHeight.toPx(), f)
                                drawRoundRect(
                                    color = lerp(primaryColor, onSurfaceColor, f),
                                    topLeft = Offset((size.width - w) / 2f, (size.height - h) / 2f),
                                    size = Size(w, h),
                                    cornerRadius = CornerRadius(h / 2f, h / 2f)
                                )
                            }
                    )
                }
                // Drawn across the full rail height (including vertical padding) so its alpha
                // graphicsLayer doesn't clip the first and last year labels at the track ends.
                YearLabels(
                    months = months,
                    monthTops = monthTops,
                    railHeightPx = railHeightPx,
                    topPaddingPx = verticalPaddingPx,
                    color = colors.onSurface,
                    focus = focus
                )
            }
        }

        if ((isFocused || showLabelAfterScroll) && containerHeightPx > 0) {
            ScrubberLabel(
                months = months,
                formats = formats,
                isFocused = isFocused,
                selectedMonth = selectedMonth,
                position = position,
                thumbFraction = thumbFraction,
                railHeightPx = railHeightPx,
                maxHeightPx = containerHeightPx.toFloat(),
                modifier = Modifier.align(Alignment.TopEnd)
            )
        }
    }
}

@Composable
private fun ScrubberLabel(
    months: List<TimelineMonth>,
    formats: TimelineDateFormats,
    isFocused: Boolean,
    selectedMonth: Int,
    position: () -> ScrubberPosition,
    thumbFraction: () -> Float,
    railHeightPx: Float,
    maxHeightPx: Float,
    modifier: Modifier = Modifier
) {
    // Only recompose the pill text when the month changes, not on every scrolled row.
    val labelMonth by remember(months, isFocused, selectedMonth, position) {
        derivedStateOf { (if (isFocused) selectedMonth else position().month).coerceIn(months.indices) }
    }
    Box(
        contentAlignment = Alignment.Center,
        modifier = modifier
            .offset {
                val labelHeightPx = LabelHeight.toPx()
                val maxY = (maxHeightPx - labelHeightPx).coerceAtLeast(0f)
                val y = (railHeightPx * thumbFraction() + RailVerticalPadding.toPx() - labelHeightPx / 2)
                    .coerceIn(0f, maxY)
                IntOffset(x = -RailWidth.roundToPx(), y = y.roundToInt())
            }
            .height(LabelHeight)
            .background(MaterialTheme.colorScheme.inverseSurface, CircleShape)
            .padding(horizontal = 14.dp)
    ) {
        Text(
            text = formats.month(months[labelMonth].yearMonth),
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.inverseOnSurface
        )
    }
}

/**
 * The track line, with a dot where each month starts when there's room for it. Both brighten with
 * [focus], from 0 to 1.
 */
@Composable
private fun RailTrack(monthTops: FloatArray, onSurface: Color, focus: () -> Float) {
    val idleTrack = remember(onSurface) { onSurface.copy(alpha = 0.25f) }
    val focusedTrack = remember(onSurface) { onSurface.copy(alpha = 0.6f) }
    val idleDot = remember(onSurface) { onSurface.copy(alpha = 0.5f) }
    val focusedDot = remember(onSurface) { onSurface.copy(alpha = 0.9f) }
    Canvas(modifier = Modifier.fillMaxSize()) {
        val f = focus()
        val trackColor = lerp(idleTrack, focusedTrack, f)
        val dotColor = lerp(idleDot, focusedDot, f)
        val x = TrackX.toPx()
        val strokeWidth = 2.dp.toPx()
        val dotRadius = 2.dp.toPx()
        val minGap = MinDotGap.toPx()
        drawLine(trackColor, Offset(x, 0f), Offset(x, size.height), strokeWidth = strokeWidth)
        var lastDotY = Float.NEGATIVE_INFINITY
        for (top in monthTops) {
            val y = top * size.height
            if (y - lastDotY < minGap) continue
            drawCircle(dotColor, radius = dotRadius, center = Offset(x, y))
            lastDotY = y
        }
    }
}

/** A label at the top of each year's newest month, skipping any that would overlap. */
@Composable
private fun YearLabels(
    months: List<TimelineMonth>,
    monthTops: FloatArray,
    railHeightPx: Float,
    topPaddingPx: Float,
    color: Color,
    focus: () -> Float
) {
    val density = LocalDensity.current
    val labels = remember(months, monthTops, railHeightPx, topPaddingPx, density) {
        val minGap = with(density) { MinYearLabelGap.toPx() }
        val offsetPx = with(density) { YearLabelOffset.roundToPx() }
        buildList<Pair<String, Int>> {
            var lastY = Float.NEGATIVE_INFINITY
            var lastYear = Int.MIN_VALUE
            val count = minOf(months.size, monthTops.size)
            for (i in 0 until count) {
                val year = months[i].yearMonth.year
                if (year == lastYear) continue
                lastYear = year
                val y = monthTops[i] * railHeightPx
                if (y - lastY < minGap) continue
                lastY = y
                add(year.toString() to ((topPaddingPx + y).roundToInt() - offsetPx))
            }
        }
    }
    Box(
        modifier = Modifier
            .fillMaxSize()
            .graphicsLayer { alpha = lerp(0.72f, 1f, focus()) }
    ) {
        val style = MaterialTheme.typography.labelSmall
        for ((text, yPx) in labels) {
            Text(
                text = text,
                style = style,
                color = color,
                modifier = Modifier
                    .offset { IntOffset(x = 0, y = yPx) }
                    .padding(start = YearLabelStart)
            )
        }
    }
}

private val RailWidth = TimelineDefaults.ScrubberWidth
private val RailVerticalPadding = 24.dp
private val YearLabelStart = 11.dp
private val TrackX = 54.dp
private val ThumbWidth = 18.dp
private val ThumbHeight = 4.dp
private val FocusedThumbWidth = 22.dp
private val FocusedThumbHeight = 8.dp
private val LabelAreaWidth = 200.dp
private val LabelHeight = 32.dp
private val MinDotGap = 8.dp
private val MinYearLabelGap = 20.dp
private val YearLabelOffset = 6.dp
private const val LabelLingerMillis = 1200L
