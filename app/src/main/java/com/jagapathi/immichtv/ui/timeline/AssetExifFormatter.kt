package com.jagapathi.immichtv.ui.timeline

import com.jagapathi.immichtv.model.ImmichAssetDetailDto
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToLong

/** Pure formatting utilities for the viewer's EXIF and asset metadata drawer. */
internal object AssetExifFormatter {

    fun formatDimensionsAndMegapixels(width: Int?, height: Int?): String? {
        if (width == null || height == null || width <= 0 || height <= 0) return null
        val megapixels = (width.toLong() * height.toLong()) / 1_000_000.0
        return if (megapixels >= 0.1) {
            String.format(Locale.US, "%d × %d · %.1f MP", width, height, megapixels)
        } else {
            "$width × $height"
        }
    }

    fun formatFileSize(bytes: Long?): String? {
        if (bytes == null || bytes <= 0L) return null
        val kb = 1024.0
        val mb = kb * 1024.0
        val gb = mb * 1024.0
        return when {
            bytes >= gb -> String.format(Locale.US, "%.2f GB", bytes / gb)
            bytes >= mb -> String.format(Locale.US, "%.1f MB", bytes / mb)
            bytes >= kb -> String.format(Locale.US, "%.0f KB", bytes / kb)
            else -> "$bytes B"
        }
    }

    fun formatCameraName(make: String?, model: String?): String? {
        val cleanMake = make?.trim()?.takeIf { it.isNotEmpty() }
        val cleanModel = model?.trim()?.takeIf { it.isNotEmpty() }
        return when {
            cleanMake == null && cleanModel == null -> null
            cleanMake == null -> cleanModel
            cleanModel == null -> cleanMake
            cleanModel.startsWith(cleanMake, ignoreCase = true) -> cleanModel
            else -> "$cleanMake $cleanModel"
        }
    }

    fun formatExposureSummary(
        fNumber: Double?,
        exposureTime: String?,
        focalLength: Double?,
        iso: Int?
    ): String? {
        val parts = buildList {
            fNumber?.takeIf { it.isFinite() && it > 0.0 }?.let { add("f/${formatDecimal(it)}") }
            exposureTime?.trim()?.takeIf { it.isNotEmpty() }?.let { raw ->
                add(if (raw.endsWith("s", ignoreCase = true)) raw else "$raw s")
            }
            focalLength?.takeIf { it.isFinite() && it > 0.0 }?.let { add("${formatDecimal(it)} mm") }
            iso?.takeIf { it > 0 }?.let { add("ISO $it") }
        }
        return parts.takeIf { it.isNotEmpty() }?.joinToString(" · ")
    }

    fun formatLocation(city: String?, state: String?, country: String?): String? {
        val cleanCity = city?.trim()?.takeIf { it.isNotEmpty() }
        val cleanState = state?.trim()?.takeIf { it.isNotEmpty() && !it.equals(cleanCity, ignoreCase = true) }
        val cleanCountry = country?.trim()?.takeIf { it.isNotEmpty() }
        val parts = listOfNotNull(cleanCity, cleanState, cleanCountry)
        return parts.takeIf { it.isNotEmpty() }?.joinToString(", ")
    }

    fun formatCoordinates(latitude: Double?, longitude: Double?): String? {
        if (latitude == null || longitude == null || !latitude.isFinite() || !longitude.isFinite()) return null
        if (latitude == 0.0 && longitude == 0.0) return null
        if (latitude !in -90.0..90.0 || longitude !in -180.0..180.0) return null
        val latDir = if (latitude >= 0.0) "N" else "S"
        val lonDir = if (longitude >= 0.0) "E" else "W"
        return String.format(Locale.US, "%.4f° %s, %.4f° %s", abs(latitude), latDir, abs(longitude), lonDir)
    }

    fun formatPeopleNames(detail: ImmichAssetDetailDto): String? =
        detail.people
            .asSequence()
            .filter { !it.isHidden }
            .map { it.name.orEmpty().trim() }
            .filter { it.isNotEmpty() }
            .distinct()
            .joinToString(", ")
            .takeIf { it.isNotEmpty() }

    private fun formatDecimal(value: Double): String {
        val rounded = (value * 10.0).roundToLong() / 10.0
        return if (rounded == rounded.toLong().toDouble()) {
            rounded.toLong().toString()
        } else {
            String.format(Locale.US, "%.1f", rounded)
        }
    }
}
