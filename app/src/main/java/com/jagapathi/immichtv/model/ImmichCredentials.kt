package com.jagapathi.immichtv.model

import androidx.annotation.Keep
import kotlinx.serialization.Serializable

/** How ImmichTV authenticates HTTP requests against an Immich server. */
@Keep
@Serializable
enum class AuthMethod {
    /** Standard user login token sent via `Authorization: Bearer <token>`. */
    SessionToken,

    /** Immich API key sent via `x-api-key: <key>` (works with OIDC/SSO and scoped permissions). */
    ApiKey
}

/** An additional HTTP header sent strictly to the profile's configured server origin. */
@Serializable
data class CustomHeader(
    val name: String,
    val value: String
)

@Serializable
data class ImmichCredentials(
    val serverUrl: String,
    val accessToken: String,
    val authMethod: AuthMethod = AuthMethod.SessionToken,
    val customHeaders: List<CustomHeader> = emptyList()
)
