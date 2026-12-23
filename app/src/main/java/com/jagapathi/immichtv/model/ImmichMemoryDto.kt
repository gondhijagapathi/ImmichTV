package com.jagapathi.immichtv.model

import kotlinx.serialization.Serializable

/** A memory as returned by `GET /api/memories`. Only the fields the app uses are declared. */
@Serializable
data class ImmichMemoryDto(
    val id: String,
    /** e.g. `"on_this_day"` or `"birthday"`. */
    val type: String = "",
    val data: ImmichMemoryDataDto? = null,
    val memoryAt: String? = null,
    val assets: List<ImmichAssetDto> = emptyList(),
    val isSaved: Boolean = false
)

@Serializable
data class ImmichMemoryDataDto(
    val year: Int? = null,
    val personId: String? = null,
    val personName: String? = null
)
