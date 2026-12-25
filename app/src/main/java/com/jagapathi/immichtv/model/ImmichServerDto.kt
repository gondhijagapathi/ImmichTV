package com.jagapathi.immichtv.model

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonPrimitive

@Serializable
data class ImmichPingResponseDto(
    val res: String = ""
)

@Serializable
data class ImmichServerVersionDto(
    val major: Int = 0,
    val minor: Int = 0,
    val patch: Int = 0,
    val prerelease: JsonPrimitive? = null
) {
    /** Formats the server version as `v<major>.<minor>.<patch>` (plus prerelease suffix if present). */
    fun formatted(): String {
        val base = "v$major.$minor.$patch"
        val pre = prerelease
            ?.takeUnless { it is JsonNull }
            ?.content
            ?.trim()
            ?.takeIf { it.isNotEmpty() }
        return if (pre != null) "$base-$pre" else base
    }
}

@Serializable
data class ImmichServerAboutDto(
    val version: String = "",
    val build: String? = null,
    val licensed: Boolean = false
)
