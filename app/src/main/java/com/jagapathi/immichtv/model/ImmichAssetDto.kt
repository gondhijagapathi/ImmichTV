package com.jagapathi.immichtv.model

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonPrimitive

/**
 * An asset as returned by Immich's memories and search endpoints (`GET /api/memories`,
 * `GET /api/search/cities`, `POST /api/search/smart`, `POST /api/search/metadata`).
 * Only the fields the app uses are declared.
 */
@Serializable
data class ImmichAssetDto(
    val id: String,
    /** `"IMAGE"`, `"VIDEO"`, `"AUDIO"`, or `"OTHER"`. */
    val type: String = "IMAGE",
    val fileCreatedAt: String? = null,
    /** Capture time in the photo's local time zone, formatted as ISO-8601 (often with a `Z` suffix). */
    val localDateTime: String? = null,
    val isFavorite: Boolean = false,
    val isTrashed: Boolean = false,
    val isArchived: Boolean = false,
    val visibility: String? = null,
    /** Milliseconds on Immich v3+ or `H:MM:SS.ffffff` string on older servers; null for images. */
    val duration: JsonPrimitive? = null,
    val thumbhash: String? = null,
    val livePhotoVideoId: String? = null,
    val stack: ImmichAssetStackDto? = null,
    val exifInfo: ImmichExifInfoDto? = null
) {
    /** True when the asset is safe to display on a shared TV (not trashed, archived, locked, or hidden). */
    val isTimelineVisible: Boolean
        get() = !isTrashed && !isArchived && (visibility == null || visibility.equals("timeline", ignoreCase = true))
}

@Serializable
data class ImmichExifInfoDto(
    val city: String? = null,
    val state: String? = null,
    val country: String? = null
)
