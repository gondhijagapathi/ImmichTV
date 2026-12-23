package com.jagapathi.immichtv.ui.timeline

import com.jagapathi.immichtv.model.TimeBucketAssetsDto
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.LocalDateTime
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

class TimelineAssetTest {

    private val json = Json { ignoreUnknownKeys = true }

    @Test
    fun `maps columns to assets and applies the local offset`() {
        val dto = json.decodeFromString<TimeBucketAssetsDto>(
            """
            {
              "id": ["a1", "a2"],
              "ownerId": ["u1", "u1"],
              "ratio": [1.333, 0.75],
              "isFavorite": [true, false],
              "visibility": ["timeline", "timeline"],
              "isTrashed": [false, false],
              "isImage": [true, false],
              "thumbhash": ["3wcKPZqAh4dweIh4iHiIiIBwCPh4", null],
              "fileCreatedAt": ["2024-05-01T20:00:00.123", "2024-05-01T02:30:00Z"],
              "localOffsetHours": [5.5, -7],
              "duration": [null, 15250],
              "projectionType": [null, null],
              "livePhotoVideoId": [null, null],
              "city": ["Hyderabad", null],
              "country": ["India", null],
              "stack": [null, null]
            }
            """
        )

        val assets = dto.toTimelineAssets()

        assertEquals(listOf("a1", "a2"), assets.map { it.id })
        // 20:00 UTC in India is 01:30 the next day.
        assertEquals(LocalDateTime.of(2024, 5, 2, 1, 30, 0, 123_000_000), assets[0].takenAt)
        assertEquals(LocalDateTime.of(2024, 4, 30, 19, 30), assets[1].takenAt)
        assertEquals(true, assets[0].isFavorite)
        assertEquals(false, assets[1].isImage)
        assertNull(assets[0].duration)
        assertEquals(15_250.milliseconds, assets[1].duration)
        assertEquals("3wcKPZqAh4dweIh4iHiIiIBwCPh4", assets[0].thumbhash)
        assertEquals("Hyderabad", assets[0].city)
        assertNull(assets[1].country)
    }

    @Test
    fun `tolerates missing optional columns and skips assets without a date`() {
        val dto = json.decodeFromString<TimeBucketAssetsDto>(
            """{"id": ["a1", "a2"], "fileCreatedAt": ["not a date", "2024-05-01T10:00:00"], "isImage": [true, true]}"""
        )

        val assets = dto.toTimelineAssets()

        assertEquals(listOf("a2"), assets.map { it.id })
        assertEquals(LocalDateTime.of(2024, 5, 1, 10, 0), assets[0].takenAt)
        assertNull(assets[0].city)
    }

    @Test
    fun `reads durations from both old and new servers`() {
        assertEquals(15.seconds + 123.milliseconds, parseDuration(JsonPrimitive("0:00:15.123000")))
        assertEquals(3_723.seconds, parseDuration(JsonPrimitive("01:02:03")))
        assertEquals(15_000.milliseconds, parseDuration(JsonPrimitive(15000)))
        // Older servers send a zero duration for photos.
        assertNull(parseDuration(JsonPrimitive("0:00:00.00000")))
        assertNull(parseDuration(JsonNull))
        assertNull(parseDuration(null))
        assertNull(parseDuration(JsonPrimitive("soon")))
    }

    @Test
    fun `reads timestamps with and without an offset as UTC`() {
        val expected = LocalDateTime.of(2024, 5, 1, 10, 0)
        assertEquals(expected, parseUtcDateTime("2024-05-01T10:00:00"))
        assertEquals(expected, parseUtcDateTime("2024-05-01T10:00:00.000Z"))
        assertEquals(expected, parseUtcDateTime("2024-05-01T12:00:00+02:00"))
        assertNull(parseUtcDateTime("yesterday"))
    }

    @Test
    fun `formats durations like a video player`() {
        assertEquals("0:07", formatDuration(7.seconds))
        assertEquals("12:34", formatDuration(754.seconds))
        assertEquals("1:02:03", formatDuration(3_723.seconds))
        assertEquals("0:00", formatDuration(0.seconds))
        assertEquals("1:00:00", formatDuration(3_600.seconds))
    }

    @Test
    fun `fast timestamp parser matches edge cases and rejects invalid dates`() {
        assertEquals(LocalDateTime.of(2024, 5, 1, 10, 0, 0, 500_000_000), parseUtcDateTime("2024-05-01T10:00:00.5"))
        assertEquals(LocalDateTime.of(2024, 5, 1, 10, 0, 0, 123_456_789), parseUtcDateTime("2024-05-01t10:00:00.123456789z"))
        assertEquals(LocalDateTime.of(2024, 5, 1, 4, 30, 0), parseUtcDateTime("2024-05-01T10:00:00+05:30"))
        assertEquals(LocalDateTime.of(2024, 5, 1, 17, 0, 0), parseUtcDateTime("2024-05-01T10:00:00-07:00"))
        assertEquals(LocalDateTime.of(2024, 2, 29, 23, 59, 59), parseUtcDateTime("2024-02-29T23:59:59Z"))
        assertEquals(LocalDateTime.of(2024, 5, 1, 8, 0, 0), parseUtcDateTime("2024-05-01T10:00:00+02:00[Europe/Berlin]"))
        assertNull(parseUtcDateTime("2023-02-29T00:00:00Z"))
        assertNull(parseUtcDateTime("2024-13-01T00:00:00Z"))
        assertNull(parseUtcDateTime("2024-05-01T24:00:00Z"))
        assertNull(parseUtcDateTime("2024-05-01T25:00:00Z"))
        assertNull(parseUtcDateTime("2024-05-01T10:00:00+19:00"))
        assertEquals(LocalDateTime.of(2024, 5, 1, 10, 0, 0), parseUtcDateTime("2024-05-01T10:00:00.Z"))
        assertNull(parseUtcDateTime("2024-05-01T10:00:00Zextra"))
    }

    @Test
    fun `rejects non-finite, negative, and overflowing durations and offsets`() {
        assertNull(parseDuration(JsonPrimitive("0:00:NaN")))
        assertNull(parseDuration(JsonPrimitive("0:00:Infinity")))
        assertNull(parseDuration(JsonPrimitive("1:00:-5")))
        assertNull(parseDuration(JsonPrimitive("99999999999999999999:00:00")))
        assertNull(parseDuration(JsonPrimitive(Double.NaN)))

        val dto = TimeBucketAssetsDto(
            id = listOf("nan", "huge"),
            fileCreatedAt = listOf("2024-05-01T10:00:00Z", "2024-05-01T10:00:00Z"),
            localOffsetHours = listOf(Double.NaN, 1e18)
        )
        val assets = dto.toTimelineAssets()
        assertEquals(listOf("nan"), assets.map { it.id })
        assertEquals(LocalDateTime.of(2024, 5, 1, 10, 0), assets[0].takenAt)
    }

    @Test
    fun `converts ImmichAssetDto keeping local wall-clock time and skipping trashed or non-visual assets`() {
        val photo = com.jagapathi.immichtv.model.ImmichAssetDto(
            id = "p1",
            type = "IMAGE",
            localDateTime = "2024-08-15T19:45:00.000Z",
            fileCreatedAt = "2024-08-15T14:15:00.000Z",
            isFavorite = true,
            thumbhash = "abc",
            exifInfo = com.jagapathi.immichtv.model.ImmichExifInfoDto(city = "Hyderabad", country = "India")
        ).toTimelineAsset()!!
        assertEquals(LocalDateTime.of(2024, 8, 15, 19, 45, 0), photo.takenAt)
        assertEquals(true, photo.isImage)
        assertEquals(true, photo.isFavorite)
        assertEquals("Hyderabad", photo.city)
        assertEquals("India", photo.country)
        assertNull(photo.duration)

        val video = com.jagapathi.immichtv.model.ImmichAssetDto(
            id = "v1",
            type = "VIDEO",
            localDateTime = null,
            fileCreatedAt = "2024-08-15T10:00:00Z",
            duration = JsonPrimitive("0:01:05.000")
        ).toTimelineAsset()!!
        assertEquals(LocalDateTime.of(2024, 8, 15, 10, 0, 0), video.takenAt)
        assertEquals(false, video.isImage)
        assertEquals(65.seconds, video.duration)

        assertEquals(
            LocalDateTime.of(2024, 8, 15, 21, 15, 0),
            parseWallClockDateTime("2024-08-15T21:15:00+05:30")
        )
        assertEquals(
            LocalDateTime.of(2024, 8, 15, 21, 15, 0),
            parseWallClockDateTime("2024-08-15T21:15:00+0530")
        )
        assertEquals(
            LocalDateTime.of(2024, 8, 15, 21, 15, 0),
            parseWallClockDateTime("2024-08-15T21:15:00+02:00[Europe/Berlin]")
        )
        assertNull(
            com.jagapathi.immichtv.model.ImmichAssetDto(
                id = "t1",
                localDateTime = "2024-08-15T10:00:00Z",
                isTrashed = true
            ).toTimelineAsset()
        )
        assertNull(
            com.jagapathi.immichtv.model.ImmichAssetDto(
                id = "arch1",
                localDateTime = "2024-08-15T10:00:00Z",
                isArchived = true
            ).toTimelineAsset()
        )
        assertNull(
            com.jagapathi.immichtv.model.ImmichAssetDto(
                id = "lock1",
                localDateTime = "2024-08-15T10:00:00Z",
                visibility = "locked"
            ).toTimelineAsset()
        )
        assertNull(
            com.jagapathi.immichtv.model.ImmichAssetDto(
                id = "a1",
                type = "AUDIO",
                localDateTime = "2024-08-15T10:00:00Z"
            ).toTimelineAsset()
        )
    }

    @Test
    fun `flatAssetGridRows moves vertically across full and partial rows`() {
        val rows = flatAssetGridRows(count = 10, columns = 7)
        assertEquals(0, rows.columnOf(0))
        assertEquals(6, rows.columnOf(6))
        // Moving down from column 5 into a 3-item final row clamps to the last item (9).
        assertEquals(9, rows.below(cell = 5, column = 5))
        // Moving up from item 9 with column 5 returns to column 5 in the first row.
        assertEquals(5, rows.above(cell = 9, column = 5))
        assertNull(rows.above(cell = 2, column = 2))
        assertNull(rows.below(cell = 8, column = 1))
    }

    @Test
    fun `parses livePhotoVideoId and stack tuples from time buckets and asset DTOs`() {
        val bucket = TimeBucketAssetsDto(
            id = listOf("live1", "stack1", "stack2", "vid1"),
            fileCreatedAt = List(4) { "2024-08-15T10:00:00.000" },
            localOffsetHours = List(4) { 0.0 },
            isImage = listOf(true, true, true, false),
            isFavorite = List(4) { false },
            livePhotoVideoId = listOf("clip-1", null, "", "ignored-on-video"),
            stack = listOf(
                null,
                kotlinx.serialization.json.buildJsonArray {
                    add(kotlinx.serialization.json.JsonPrimitive("stk-1"))
                    add(kotlinx.serialization.json.JsonPrimitive(3))
                },
                kotlinx.serialization.json.buildJsonArray {
                    add(kotlinx.serialization.json.JsonPrimitive("stk-2"))
                    add(kotlinx.serialization.json.JsonPrimitive("4"))
                },
                kotlinx.serialization.json.buildJsonArray {
                    add(kotlinx.serialization.json.JsonPrimitive("stk-single"))
                    add(kotlinx.serialization.json.JsonPrimitive(1))
                }
            )
        )
        val assets = bucket.toTimelineAssets()
        assertEquals("clip-1", assets[0].livePhotoVideoId)
        assertNull(assets[0].stackId)
        assertEquals("stk-1", assets[1].stackId)
        assertEquals(3, assets[1].stackCount)
        assertEquals("stk-2", assets[2].stackId)
        assertEquals(4, assets[2].stackCount)
        assertNull(assets[3].livePhotoVideoId)
        assertNull(assets[3].stackId)

        val dtoAsset = com.jagapathi.immichtv.model.ImmichAssetDto(
            id = "dto1",
            type = "IMAGE",
            localDateTime = "2024-08-15T10:00:00.000Z",
            livePhotoVideoId = "clip-dto",
            stack = com.jagapathi.immichtv.model.ImmichAssetStackDto(id = "stk-dto", assetCount = 2)
        ).toTimelineAsset()!!
        assertEquals("clip-dto", dtoAsset.livePhotoVideoId)
        assertEquals("stk-dto", dtoAsset.stackId)
        assertEquals(2, dtoAsset.stackCount)
    }
}
