package com.jagapathi.immichtv.model

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonPrimitive

/**
 * Full metadata for a single asset returned by `GET /api/assets/{id}`. Used lazily by the viewer's
 * info/EXIF drawer so timeline scrolling stays lightweight.
 */
@Serializable
data class ImmichAssetDetailDto(
    val id: String,
    val originalFileName: String? = null,
    val originalMimeType: String? = null,
    val type: String = "IMAGE",
    val fileCreatedAt: String? = null,
    val localDateTime: String? = null,
    val isFavorite: Boolean = false,
    val isArchived: Boolean = false,
    val isTrashed: Boolean = false,
    val visibility: String? = null,
    val duration: JsonPrimitive? = null,
    val thumbhash: String? = null,
    val livePhotoVideoId: String? = null,
    val width: Int? = null,
    val height: Int? = null,
    val exifInfo: ImmichFullExifInfoDto? = null,
    val stack: ImmichAssetStackDto? = null,
    val people: List<ImmichAssetPersonDto> = emptyList()
)

@Serializable
data class ImmichFullExifInfoDto(
    val make: String? = null,
    val model: String? = null,
    val lensModel: String? = null,
    val fNumber: Double? = null,
    val focalLength: Double? = null,
    val iso: Int? = null,
    val exposureTime: String? = null,
    val exifImageWidth: Int? = null,
    val exifImageHeight: Int? = null,
    val fileSizeInByte: Long? = null,
    val city: String? = null,
    val state: String? = null,
    val country: String? = null,
    val latitude: Double? = null,
    val longitude: Double? = null,
    val description: String? = null,
    val dateTimeOriginal: String? = null,
    val rating: Int? = null
)

@Serializable
data class ImmichAssetStackDto(
    val id: String,
    val assetCount: Int = 0,
    val primaryAssetId: String? = null
)

@Serializable
data class ImmichAssetPersonDto(
    val id: String,
    val name: String? = null,
    val isHidden: Boolean = false
)

/** A group of stacked assets returned by `GET /api/stacks/{id}`. */
@Serializable
data class ImmichStackDto(
    val id: String,
    val primaryAssetId: String? = null,
    val assets: List<ImmichAssetDto> = emptyList()
)
