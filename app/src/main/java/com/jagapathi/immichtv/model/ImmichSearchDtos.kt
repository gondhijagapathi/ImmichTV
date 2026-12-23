package com.jagapathi.immichtv.model

import kotlinx.serialization.Serializable

/** Request body for `POST /api/search/smart`. */
@Serializable
data class ImmichSmartSearchRequestDto(
    val query: String,
    val page: Int,
    val size: Int,
    val visibility: String,
    val withExif: Boolean
)

/** Request body for `POST /api/search/metadata`. */
@Serializable
data class ImmichMetadataSearchRequestDto(
    val visibility: String,
    val withExif: Boolean,
    val size: Int,
    val order: String,
    val city: String? = null,
    val state: String? = null,
    val country: String? = null,
    val page: Int? = null,
    val cursor: String? = null
)

/** Wrapper returned by `POST /api/search/smart` and `POST /api/search/metadata`. */
@Serializable
data class ImmichSearchResponseDto(
    val assets: ImmichSearchAssetPageDto = ImmichSearchAssetPageDto()
)

@Serializable
data class ImmichSearchAssetPageDto(
    val items: List<ImmichAssetDto> = emptyList(),
    val count: Int = 0,
    val total: Int = 0,
    val nextPage: String? = null,
    val nextCursor: String? = null
)
