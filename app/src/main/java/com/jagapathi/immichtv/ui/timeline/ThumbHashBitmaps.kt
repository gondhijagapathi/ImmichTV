package com.jagapathi.immichtv.ui.timeline

import android.graphics.Bitmap
import android.util.Log
import android.util.LruCache
import androidx.compose.runtime.Composable
import androidx.compose.runtime.RememberObserver
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.unit.IntSize
import com.jagapathi.immichtv.util.ThumbHash
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import java.util.Base64
import java.util.concurrent.atomic.AtomicInteger
import kotlin.math.roundToInt

// Placeholders are tiny (2–4 KB), so keeping a few hundred covers several screens of tiles.
private class CachedThumbHash(val bitmap: Bitmap, val imageBitmap: ImageBitmap)

private val placeholderCache = LruCache<String, CachedThumbHash>(512)
private val cacheGeneration = AtomicInteger(0)

/** Drops cached placeholder bitmaps, e.g. on sign-out. */
internal fun clearThumbHashCache() {
    synchronized(placeholderCache) {
        cacheGeneration.incrementAndGet()
        placeholderCache.evictAll()
    }
}

/** Returns an already-decoded placeholder without doing any work on the calling thread. */
internal fun cachedThumbHashBitmap(hash: String?): Bitmap? =
    if (hash.isNullOrEmpty()) null else placeholderCache.get(hash)?.bitmap

/** The placeholder for a base64 ThumbHash, or null if there's none or it can't be decoded. */
internal fun thumbHashBitmap(hash: String?): Bitmap? = cachedThumbHash(hash)?.bitmap

private fun cachedThumbHash(hash: String?): CachedThumbHash? {
    if (hash.isNullOrEmpty()) return null
    val generation = cacheGeneration.get()
    placeholderCache.get(hash)?.let { return it }
    return try {
        val image = ThumbHash.decode(Base64.getDecoder().decode(hash))
        val config = if (image.hasAlpha) Bitmap.Config.ARGB_8888 else Bitmap.Config.RGB_565
        val bitmap = Bitmap.createBitmap(image.argb, image.width, image.height, config)
        CachedThumbHash(bitmap, bitmap.asImageBitmap()).also { entry ->
            synchronized(placeholderCache) {
                if (cacheGeneration.get() == generation) placeholderCache.put(hash, entry)
            }
        }
    } catch (e: Exception) {
        // A malformed hash only costs the placeholder.
        Log.w("ThumbHash", "Couldn't decode thumbhash", e)
        null
    }
}

/**
 * The placeholder for a base64 ThumbHash, decoded in the background. Decoding is bounded to two
 * threads so it can't starve the UI thread or image decoding while scrolling, and callers can
 * [cancel][ThumbHashPlaceholder.cancel] it as soon as the real thumbnail loads.
 */
@Composable
internal fun rememberThumbHashPlaceholder(hash: String?): ThumbHashPlaceholder? {
    if (hash.isNullOrEmpty()) return null
    return remember(hash) { ThumbHashPlaceholder(hash) }
}

@Composable
internal fun rememberThumbHashPainter(hash: String?): Painter? = rememberThumbHashPlaceholder(hash)?.painter

/**
 * Starts decoding once its tile is in the composition and cancels pending work if the tile leaves
 * before finishing or its real thumbnail loads first, so rapid scrubbing doesn't queue hundreds of
 * off-screen decodes ahead of visible tiles. Completed bitmaps stay in [placeholderCache].
 */
internal class ThumbHashPlaceholder(private val hash: String) : RememberObserver {
    val painter: Painter = ThumbHashPainter(placeholderCache.get(hash)?.imageBitmap)
    private val thumbPainter get() = painter as ThumbHashPainter
    private var job: Job? = null

    private var imageLoaded = false

    @Volatile
    private var cancelled = false

    override fun onRemembered() {
        if (imageLoaded || thumbPainter.image != null || job != null) return
        cancelled = false
        job = decodeScope.launch {
            val decoded = cachedThumbHash(hash)?.imageBitmap ?: return@launch
            if (!cancelled) thumbPainter.image = decoded
        }
    }

    /** Stops decoding or publishing the placeholder once the real image is ready. */
    fun cancel() {
        imageLoaded = true
        stop()
    }

    override fun onForgotten() {
        stop()
    }

    override fun onAbandoned() {
        stop()
    }

    private fun stop() {
        cancelled = true
        job?.cancel()
        job = null
    }
}

private val decodeScope = CoroutineScope(SupervisorJob() + Dispatchers.Default.limitedParallelism(2))

/** Draws [image] like a [androidx.compose.ui.graphics.painter.BitmapPainter], or nothing while it's null. */
private class ThumbHashPainter(cached: ImageBitmap?) : Painter() {
    var image by mutableStateOf(cached)

    private var alpha = 1f
    private var colorFilter: ColorFilter? = null

    override val intrinsicSize: Size
        get() = image?.let { Size(it.width.toFloat(), it.height.toFloat()) } ?: Size.Unspecified

    override fun DrawScope.onDraw() {
        val image = image ?: return
        drawImage(image, dstSize = IntSize(size.width.roundToInt(), size.height.roundToInt()), alpha = alpha, colorFilter = colorFilter)
    }

    // Applied while drawing, so fading into the thumbnail doesn't need an offscreen layer.
    override fun applyAlpha(alpha: Float): Boolean {
        this.alpha = alpha
        return true
    }

    override fun applyColorFilter(colorFilter: ColorFilter?): Boolean {
        this.colorFilter = colorFilter
        return true
    }
}
