package com.jagapathi.immichtv.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.qrcode.QRCodeWriter
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel
import kotlin.math.floor

/** Pure-Kotlin boolean matrix representing a QR code, suitable for crisp vector rendering and JVM tests. */
class QrMatrix(
    val size: Int,
    private val modules: BooleanArray
) {
    init {
        require(size > 0) { "QR matrix size must be positive" }
        require(modules.size == size * size) { "Module count must equal size * size" }
    }

    operator fun get(x: Int, y: Int): Boolean = modules[y * size + x]
}

/** Encodes [content] into a [QrMatrix] with a quiet-zone margin, or null if encoding fails. */
fun encodeQrMatrix(content: String, quietZoneModules: Int = 1): QrMatrix? {
    if (content.isBlank()) return null
    return try {
        val hints = mapOf(
            EncodeHintType.ERROR_CORRECTION to ErrorCorrectionLevel.M,
            EncodeHintType.MARGIN to quietZoneModules.coerceAtLeast(0),
            EncodeHintType.CHARACTER_SET to Charsets.UTF_8.name()
        )
        val bitMatrix = QRCodeWriter().encode(content, BarcodeFormat.QR_CODE, 0, 0, hints)
        val width = bitMatrix.width
        val height = bitMatrix.height
        val size = maxOf(width, height)
        val modules = BooleanArray(size * size)
        for (y in 0 until height) {
            val rowOffset = y * size
            for (x in 0 until width) {
                modules[rowOffset + x] = bitMatrix.get(x, y)
            }
        }
        QrMatrix(size = size, modules = modules)
    } catch (_: Exception) {
        null
    }
}

/**
 * Renders [content] as a crisp, high-contrast QR code on a white card so phone cameras can scan it
 * reliably across a living room from any TV DPI.
 */
@Composable
fun QrCodeBox(
    content: String,
    contentDescription: String?,
    modifier: Modifier = Modifier
) {
    val matrix = remember(content) { encodeQrMatrix(content) }
    Box(
        modifier = modifier
            .aspectRatio(1f)
            .background(Color.White, RoundedCornerShape(12.dp))
            .padding(12.dp)
            .semantics {
                if (contentDescription != null) {
                    this.contentDescription = contentDescription
                }
            }
    ) {
        if (matrix != null) {
            Canvas(modifier = Modifier.fillMaxSize()) {
                val cellSize = floor(minOf(size.width, size.height) / matrix.size).coerceAtLeast(1f)
                val gridPixels = cellSize * matrix.size
                val offsetX = (size.width - gridPixels) / 2f
                val offsetY = (size.height - gridPixels) / 2f
                val moduleSize = Size(cellSize, cellSize)
                for (y in 0 until matrix.size) {
                    val top = offsetY + y * cellSize
                    for (x in 0 until matrix.size) {
                        if (matrix[x, y]) {
                            drawRect(
                                color = Color.Black,
                                topLeft = Offset(offsetX + x * cellSize, top),
                                size = moduleSize
                            )
                        }
                    }
                }
            }
        }
    }
}
