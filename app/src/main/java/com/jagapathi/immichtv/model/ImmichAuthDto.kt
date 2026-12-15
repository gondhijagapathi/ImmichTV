package com.jagapathi.immichtv.model

import kotlinx.serialization.Serializable

@Serializable
data class ImmichLoginRequestDto(
    val email: String,
    val password: String
)

@Serializable
data class ImmichLoginResponseDto(
    val accessToken: String,
    val userId: String,
    val userEmail: String? = null,
    val name: String? = null,
    val profileImagePath: String? = null
)
