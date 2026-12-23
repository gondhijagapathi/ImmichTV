package com.jagapathi.immichtv.ui.timeline

import androidx.compose.runtime.Immutable
import com.jagapathi.immichtv.model.ImmichAssetDto
import com.jagapathi.immichtv.model.TimeBucketAssetsDto
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import java.time.DateTimeException
import java.time.LocalDateTime
import java.time.OffsetDateTime
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.time.format.DateTimeParseException
import kotlin.math.abs
import kotlin.math.roundToLong
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds

/** A photo or video on a timeline. */
@Immutable
data class TimelineAsset(
    val id: String,
    /** When it was taken, in the time zone it was taken in. Used for day headers. */
    val takenAt: LocalDateTime,
    val isImage: Boolean,
    val isFavorite: Boolean,
    /** How long a video runs, or null for photos. */
    val duration: Duration?,
    /** Base64 [ThumbHash][com.jagapathi.immichtv.util.ThumbHash] placeholder, if the server made one. */
    val thumbhash: String?,
    val city: String?,
    val country: String?,
    /** Companion motion video asset ID for iOS Live Photos / Android Motion Photos, if present. */
    val livePhotoVideoId: String? = null,
    /** Stack ID when this asset is the primary item of a stack of 2+ assets. */
    val stackId: String? = null,
    /** Total number of assets in the stack when [stackId] is non-null, else 0. */
    val stackCount: Int = 0
)

/** Converts an [ImmichAssetDto] from memories, search, or stacks into a viewable [TimelineAsset]. */
fun ImmichAssetDto.toTimelineAsset(): TimelineAsset? {
    if (!isTimelineVisible) return null
    if (type.equals("AUDIO", ignoreCase = true) || type.equals("OTHER", ignoreCase = true)) return null
    val takenAt = localDateTime?.let(::parseWallClockDateTime)
        ?: fileCreatedAt?.let(::parseUtcDateTime)
        ?: return null
    val isImage = !type.equals("VIDEO", ignoreCase = true)
    val validStack = stack?.takeIf { it.id.isNotBlank() && it.assetCount > 1 }
    return TimelineAsset(
        id = id,
        takenAt = takenAt,
        isImage = isImage,
        isFavorite = isFavorite,
        duration = if (isImage) null else parseDuration(duration),
        thumbhash = thumbhash?.takeIf { it.isNotBlank() },
        city = exifInfo?.city?.takeIf { it.isNotBlank() },
        country = exifInfo?.country?.takeIf { it.isNotBlank() },
        livePhotoVideoId = if (isImage) livePhotoVideoId?.takeIf { it.isNotBlank() } else null,
        stackId = validStack?.id,
        stackCount = validStack?.assetCount ?: 0
    )
}

/**
 * Reads an ISO-8601 wall-clock timestamp (such as Immich's `localDateTime`), keeping the local
 * date and time fields as-is without converting a trailing `Z`, offset, or `[ZoneId]` into UTC.
 */
internal fun parseWallClockDateTime(value: String): LocalDateTime? {
    val trimmed = value.trim()
    if (trimmed.length < 19) return null
    // Strip optional bracketed IANA zone suffix (e.g. "[Europe/Berlin]").
    val bracketIndex = trimmed.indexOf('[')
    val base = if (bracketIndex >= 19) trimmed.substring(0, bracketIndex) else trimmed
    val len = base.length
    val withoutZone = when {
        base.endsWith("Z", ignoreCase = true) -> base.dropLast(1)
        len >= 25 &&
            (base[len - 6] == '+' || base[len - 6] == '-') &&
            base[len - 3] == ':' &&
            base[len - 5].isDigit() && base[len - 4].isDigit() &&
            base[len - 2].isDigit() && base[len - 1].isDigit() -> base.dropLast(6)
        len >= 24 &&
            (base[len - 5] == '+' || base[len - 5] == '-') &&
            base[len - 4].isDigit() && base[len - 3].isDigit() &&
            base[len - 2].isDigit() && base[len - 1].isDigit() -> base.dropLast(5)
        else -> base
    }
    return parseUtcDateTime(withoutZone)
}

/** Turns Immich's column-by-column response into one [TimelineAsset] per asset. */
fun TimeBucketAssetsDto.toTimelineAssets(): List<TimelineAsset> {
    val count = id.size
    val result = ArrayList<TimelineAsset>(count)
    for (i in 0 until count) {
        // An asset without a usable date can't be placed on the timeline.
        val rawDate = if (i < fileCreatedAt.size) fileCreatedAt[i] else continue
        val utc = parseUtcDateTime(rawDate) ?: continue
        val rawOffset = if (i < localOffsetHours.size) localOffsetHours[i] ?: 0.0 else 0.0
        val offsetSeconds = if (rawOffset.isFinite()) (rawOffset * 3600).roundToLong() else 0L
        val takenAt = if (offsetSeconds == 0L) {
            utc
        } else {
            try {
                utc.plusSeconds(offsetSeconds)
            } catch (_: DateTimeException) {
                continue
            }
        }
        val image = if (i < isImage.size) isImage[i] else true
        val livePhotoId = if (image && i < livePhotoVideoId.size) {
            livePhotoVideoId[i]?.takeIf { it.isNotBlank() }
        } else {
            null
        }
        val stackTuple = if (i < stack.size) parseStackTuple(stack[i]) else null
        result.add(
            TimelineAsset(
                id = id[i],
                takenAt = takenAt,
                isImage = image,
                isFavorite = if (i < isFavorite.size) isFavorite[i] else false,
                duration = if (image || i >= duration.size) null else parseDuration(duration[i]),
                thumbhash = if (i < thumbhash.size) thumbhash[i] else null,
                city = if (i < city.size) city[i] else null,
                country = if (i < country.size) country[i] else null,
                livePhotoVideoId = livePhotoId,
                stackId = stackTuple?.first,
                stackCount = stackTuple?.second ?: 0
            )
        )
    }
    return result
}

/** Parses an Immich time-bucket stack tuple (`[stackId, assetCount]`) if it represents 2+ assets. */
internal fun parseStackTuple(tuple: JsonArray?): Pair<String, Int>? {
    if (tuple == null || tuple.size < 2) return null
    val stackId = (tuple[0] as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotBlank() } ?: return null
    val assetCount = (tuple[1] as? JsonPrimitive)?.contentOrNull?.toIntOrNull()?.takeIf { it > 1 } ?: return null
    return stackId to assetCount
}

/** Reads a UTC timestamp that may or may not carry an offset (`...10:00:00` or `...10:00:00Z`). */
internal fun parseUtcDateTime(value: String): LocalDateTime? {
    val len = value.length
    // Fast path for standard ISO-8601 `YYYY-MM-DDTHH:MM:SS[.fff...][Z|±HH:MM]`, avoiding
    // DateTimeFormatter.parseBest's allocation and failed-OffsetDateTime fallback on naive timestamps.
    if (len >= 19 &&
        value[4] == '-' && value[7] == '-' &&
        (value[10] == 'T' || value[10] == 't') &&
        value[13] == ':' && value[16] == ':'
    ) {
        val year = parseDigits(value, 0, 4)
        val month = parseDigits(value, 5, 2)
        val day = parseDigits(value, 8, 2)
        val hour = parseDigits(value, 11, 2)
        val minute = parseDigits(value, 14, 2)
        val second = parseDigits(value, 17, 2)
        if (year >= 0 && month in 1..12 && day in 1..31 && hour in 0..23 && minute in 0..59 && second in 0..59) {
            var pos = 19
            var nanos = 0
            var supported = true
            if (pos < len && value[pos] == '.') {
                pos++
                val fracStart = pos
                var scale = 100_000_000
                while (pos < len) {
                    val d = value[pos] - '0'
                    if (d !in 0..9) break
                    if (scale == 0) {
                        supported = false
                        break
                    }
                    nanos += d * scale
                    scale /= 10
                    pos++
                }
                if (pos == fracStart) supported = false
            }
            if (supported) {
                var offsetSeconds = 0
                var matched = false
                if (pos == len) {
                    matched = true
                } else {
                    val c = value[pos]
                    if ((c == 'Z' || c == 'z') && pos + 1 == len) {
                        matched = true
                    } else if ((c == '+' || c == '-') && pos + 6 == len && value[pos + 3] == ':') {
                        val offH = parseDigits(value, pos + 1, 2)
                        val offM = parseDigits(value, pos + 4, 2)
                        if (offH in 0..18 && offM in 0..59) {
                            val total = offH * 3600 + offM * 60
                            if (abs(total) <= 18 * 3600) {
                                offsetSeconds = if (c == '+') total else -total
                                matched = true
                            }
                        }
                    }
                }
                if (matched) {
                    return try {
                        val local = LocalDateTime.of(year, month, day, hour, minute, second, nanos)
                        if (offsetSeconds == 0) local else local.minusSeconds(offsetSeconds.toLong())
                    } catch (_: DateTimeException) {
                        null
                    }
                }
            }
        }
    }
    return try {
        when (val parsed = DateTimeFormatter.ISO_DATE_TIME.parseBest(value, OffsetDateTime::from, LocalDateTime::from)) {
            is OffsetDateTime -> parsed.withOffsetSameInstant(ZoneOffset.UTC).toLocalDateTime()
            is LocalDateTime -> parsed
            else -> null
        }
    } catch (_: DateTimeParseException) {
        null
    }
}

private fun parseDigits(text: String, start: Int, count: Int): Int {
    var result = 0
    for (i in start until start + count) {
        val d = text[i] - '0'
        if (d !in 0..9) return -1
        result = result * 10 + d
    }
    return result
}

/** Reads a duration sent as milliseconds (Immich v3+) or as `H:MM:SS.ffffff` (older servers). */
internal fun parseDuration(value: JsonPrimitive?): Duration? {
    if (value == null || value is JsonNull) return null
    val millis = if (value.isString) {
        parseClockMillis(value.content)
    } else {
        value.doubleOrNull?.takeIf { it.isFinite() }?.roundToLong()
    }
    return millis?.takeIf { it > 0 }?.milliseconds
}

private fun parseClockMillis(text: String): Long? {
    val first = text.indexOf(':')
    if (first <= 0) return null
    val second = text.indexOf(':', first + 1)
    if (second <= first + 1 || text.indexOf(':', second + 1) >= 0) return null
    val hours = parseUnsignedLong(text, 0, first) ?: return null
    val minutes = parseUnsignedLong(text, first + 1, second) ?: return null
    val seconds = text.substring(second + 1).toDoubleOrNull()?.takeIf { it.isFinite() && it >= 0.0 } ?: return null
    val wholeMillis = try {
        Math.addExact(Math.multiplyExact(hours, 3_600_000L), Math.multiplyExact(minutes, 60_000L))
    } catch (_: ArithmeticException) {
        return null
    }
    return try {
        Math.addExact(wholeMillis, (seconds * 1000).roundToLong())
    } catch (_: ArithmeticException) {
        null
    }
}

private fun parseUnsignedLong(text: String, start: Int, end: Int): Long? {
    if (start >= end) return null
    var value = 0L
    for (i in start until end) {
        val d = text[i] - '0'
        if (d !in 0..9) return null
        if (value > (Long.MAX_VALUE - d) / 10L) return null
        value = value * 10L + d
    }
    return value
}
