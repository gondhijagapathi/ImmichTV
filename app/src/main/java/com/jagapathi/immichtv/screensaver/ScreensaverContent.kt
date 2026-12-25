package com.jagapathi.immichtv.screensaver

import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import coil3.ImageLoader
import coil3.compose.AsyncImage
import coil3.compose.LocalPlatformContext
import coil3.request.ImageRequest
import coil3.request.allowRgb565
import coil3.request.crossfade
import coil3.size.Precision
import coil3.size.Scale
import coil3.size.Size as CoilSize
import com.jagapathi.immichtv.R
import com.jagapathi.immichtv.data.ScreensaverPreferences
import com.jagapathi.immichtv.ui.timeline.AmbientClockText
import com.jagapathi.immichtv.ui.timeline.rememberTimelineDateFormats
import kotlinx.coroutines.delay

/**
 * Full-screen ambient photo presentation shared by [ImmichDreamService] and the in-app screensaver
 * preview. Includes smooth crossfades, optional gentle Ken Burns motion, OLED burn-in pixel shift
 * on static clock/caption overlays, and automatic preview fallback on fullsize errors.
 */
@Composable
internal fun ScreensaverScreen(
    feedState: ScreensaverUiState,
    imageLoader: ImageLoader?,
    onRequestRefresh: () -> Unit,
    modifier: Modifier = Modifier
) {
    val formats = rememberTimelineDateFormats()
    val shiftStep = rememberBurnInShiftStep()
    val shiftOffset = BurnInOffsets[shiftStep % BurnInOffsets.size]

    Box(
        contentAlignment = Alignment.Center,
        modifier = modifier
            .fillMaxSize()
            .background(Color.Black)
    ) {
        when (feedState) {
            ScreensaverUiState.Loading -> CircularProgressIndicator(color = Color.White.copy(alpha = 0.65f))
            is ScreensaverUiState.Message -> AmbientMessageScreen(
                message = stringResource(feedState.messageRes),
                shiftOffset = shiftOffset
            )
            is ScreensaverUiState.Playing -> if (imageLoader == null) {
                CircularProgressIndicator(color = Color.White.copy(alpha = 0.65f))
            } else {
                ScreensaverSlideshowCanvas(
                    slides = feedState.slides,
                    preferences = feedState.preferences,
                    imageLoader = imageLoader,
                    formats = formats,
                    shiftOffset = shiftOffset,
                    onCycleFinished = onRequestRefresh
                )
            }
        }
    }
}

internal sealed interface ScreensaverUiState {
    data object Loading : ScreensaverUiState
    data class Message(val messageRes: Int) : ScreensaverUiState
    data class Playing(
        val slides: List<ScreensaverSlide>,
        val preferences: ScreensaverPreferences
    ) : ScreensaverUiState
}

private data class ActiveScreensaverSlide(
    val index: Int,
    val slide: ScreensaverSlide
)

@Composable
private fun ScreensaverSlideshowCanvas(
    slides: List<ScreensaverSlide>,
    preferences: ScreensaverPreferences,
    imageLoader: ImageLoader,
    formats: com.jagapathi.immichtv.ui.timeline.TimelineDateFormats,
    shiftOffset: IntOffset,
    onCycleFinished: () -> Unit
) {
    if (slides.isEmpty()) {
        AmbientMessageScreen(
            message = stringResource(R.string.screensaver_empty_hint),
            shiftOffset = shiftOffset
        )
        return
    }

    val context = LocalPlatformContext.current
    val windowSize = LocalWindowInfo.current.containerSize
    val targetSize = remember(windowSize) {
        CoilSize(windowSize.width.coerceAtLeast(1), windowSize.height.coerceAtLeast(1))
    }
    val currentOnCycleFinished by rememberUpdatedState(onCycleFinished)

    var currentIndex by remember(slides) { mutableIntStateOf(0) }
    var cycleCount by remember(slides) { mutableIntStateOf(0) }
    var consecutiveErrors by remember(slides) { mutableIntStateOf(0) }
    var failedAdvanceToken by remember(slides) { mutableIntStateOf(0) }
    val safeIndex = currentIndex.coerceIn(0, slides.lastIndex)
    val slide = slides[safeIndex]
    val nextSlide = slides[(safeIndex + 1) % slides.size]

    // Preload the upcoming slide so transitions stay smooth.
    LaunchedEffect(nextSlide.imageUrl, targetSize, imageLoader) {
        val request = ImageRequest.Builder(context)
            .data(nextSlide.imageUrl)
            .size(targetSize)
            .scale(Scale.FIT)
            .precision(Precision.INEXACT)
            .allowRgb565(false)
            .crossfade(false)
            .build()
        imageLoader.enqueue(request)
    }

    fun advanceToNextSlide() {
        val next = safeIndex + 1
        if (next >= slides.size) {
            currentOnCycleFinished()
            currentIndex = 0
            cycleCount++
        } else {
            currentIndex = next
        }
    }

    // Backed-off skip when an individual slide fails completely; stops fast-skipping once all slides fail.
    LaunchedEffect(failedAdvanceToken) {
        if (failedAdvanceToken == 0) return@LaunchedEffect
        if (consecutiveErrors < slides.size && slides.size > 1) {
            delay(ErrorSkipBackoffMillis)
            advanceToNextSlide()
        }
    }

    // Advance slides on interval; cycleCount guarantees periodic refresh even when slides.size == 1.
    LaunchedEffect(slides, safeIndex, cycleCount, preferences.intervalSeconds) {
        delay(preferences.intervalSeconds * 1000L)
        advanceToNextSlide()
    }

    Box(modifier = Modifier.fillMaxSize()) {
        // Pair(index, slide) freezes each slide's Ken Burns direction and fallback state across crossfades.
        Crossfade(
            targetState = ActiveScreensaverSlide(safeIndex, slide),
            animationSpec = tween(ScreensaverCrossfadeMillis),
            label = "screensaver_crossfade",
            modifier = Modifier
                .fillMaxSize()
                .clipToBounds()
        ) { target ->
            val activeSlide = target.slide
            val slideKey = "${target.index}:${activeSlide.asset.id}"
            var useFallbackUrl by remember(slideKey) { mutableStateOf(false) }
            val progress = remember(slideKey) { Animatable(0f) }
            LaunchedEffect(slideKey, preferences.kenBurns, preferences.intervalSeconds) {
                if (!preferences.kenBurns) return@LaunchedEffect
                progress.snapTo(0f)
                progress.animateTo(
                    targetValue = 1f,
                    animationSpec = tween(
                        durationMillis = (preferences.intervalSeconds * 1000).coerceAtLeast(1000),
                        easing = LinearEasing
                    )
                )
            }
            val signX = if (target.index % 2 == 0) 1f else -1f
            val signY = if ((target.index / 2) % 2 == 0) 1f else -1f
            val url = if (useFallbackUrl) activeSlide.fallbackUrl else activeSlide.imageUrl
            val request = remember(url, targetSize, context) {
                ImageRequest.Builder(context)
                    .data(url)
                    .size(targetSize)
                    .scale(Scale.FIT)
                    .precision(Precision.INEXACT)
                    .allowRgb565(false)
                    .crossfade(false)
                    .build()
            }
            AsyncImage(
                model = request,
                imageLoader = imageLoader,
                contentDescription = null,
                contentScale = ContentScale.Fit,
                onSuccess = {
                    if (target.index == safeIndex) consecutiveErrors = 0
                },
                onError = {
                    if (!useFallbackUrl && activeSlide.imageUrl != activeSlide.fallbackUrl) {
                        useFallbackUrl = true
                    } else if (target.index == safeIndex) {
                        consecutiveErrors++
                        failedAdvanceToken++
                    }
                },
                modifier = Modifier
                    .fillMaxSize()
                    .graphicsLayer {
                        if (preferences.kenBurns) {
                            val t = progress.value
                            val scale = 1f + 0.06f * t
                            scaleX = scale
                            scaleY = scale
                            translationX = size.width * 0.014f * t * signX
                            translationY = size.height * 0.010f * t * signY
                        }
                    }
            )
        }

        if (preferences.showClock || preferences.showCaption) {
            val place = listOfNotNull(slide.asset.city, slide.asset.country).joinToString(", ")
            Column(
                modifier = Modifier
                    .align(Alignment.BottomStart)
                    .fillMaxWidth()
                    .background(ScreensaverScrim)
                    .padding(horizontal = 56.dp, vertical = 40.dp)
                    .offset { shiftOffset }
            ) {
                if (preferences.showClock) {
                    AmbientClockText(
                        style = MaterialTheme.typography.displayMedium,
                        color = Color.White.copy(alpha = 0.92f)
                    )
                }
                if (preferences.showCaption) {
                    val caption = listOfNotNull(
                        formats.fullDate(slide.asset.takenAt),
                        place.takeIf { it.isNotEmpty() }
                    ).joinToString(" · ")
                    Text(
                        text = caption,
                        style = MaterialTheme.typography.titleMedium,
                        color = Color.White.copy(alpha = 0.80f)
                    )
                }
            }
        }
    }
}

@Composable
private fun AmbientMessageScreen(
    message: String,
    shiftOffset: IntOffset
) {
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(16.dp),
        modifier = Modifier
            .padding(horizontal = 64.dp)
            .offset { shiftOffset }
    ) {
        AmbientClockText(
            style = MaterialTheme.typography.displayLarge,
            color = Color.White.copy(alpha = 0.85f)
        )
        Text(
            text = message,
            style = MaterialTheme.typography.bodyLarge,
            color = Color.White.copy(alpha = 0.55f),
            textAlign = TextAlign.Center
        )
    }
}

@Composable
private fun rememberBurnInShiftStep(): Int {
    var step by remember { mutableIntStateOf(0) }
    LaunchedEffect(Unit) {
        while (true) {
            delay(BurnInShiftIntervalMillis)
            step = (step + 1) % BurnInOffsets.size
        }
    }
    return step
}

private val BurnInOffsets = listOf(
    IntOffset(0, 0),
    IntOffset(12, -8),
    IntOffset(-10, -4),
    IntOffset(6, 10),
    IntOffset(-8, 6)
)
private val ScreensaverScrim = Brush.verticalGradient(listOf(Color.Transparent, Color.Black.copy(alpha = 0.72f)))
private const val ScreensaverCrossfadeMillis = 900
private const val BurnInShiftIntervalMillis = 60_000L
private const val ErrorSkipBackoffMillis = 1_500L
