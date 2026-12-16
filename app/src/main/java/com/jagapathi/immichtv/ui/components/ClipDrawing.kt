package com.jagapathi.immichtv.ui.components

import android.os.Build
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.addOutline
import androidx.compose.ui.graphics.drawscope.clipPath

/**
 * Clips what the modifiers after it draw to [shape].
 *
 * On Android 10 (API 29) and later, `Modifier.clip` is backed by a lightweight native `RenderNode`
 * rather than a `View`, which lets Skia use an analytic rounded-rect clip (instead of an expensive
 * `clipPath` coverage mask) and isolates each tile's display list so updating one tile doesn't
 * re-record the whole screen. On Android 9 (API 28), each layer is still backed by a `View`, so
 * we fall back to clipping in the draw pass.
 */
internal fun Modifier.clipDrawing(shape: Shape): Modifier =
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
        clip(shape)
    } else {
        drawWithCache {
            val path = Path().apply { addOutline(shape.createOutline(size, layoutDirection, this@drawWithCache)) }
            onDrawWithContent {
                clipPath(path) { this@onDrawWithContent.drawContent() }
            }
        }
    }
