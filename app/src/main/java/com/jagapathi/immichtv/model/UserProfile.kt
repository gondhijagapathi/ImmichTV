package com.jagapathi.immichtv.model

import kotlinx.serialization.Serializable
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

@Serializable
data class UserProfile(
    val id: String,
    val name: String,
    val profilePictureUrl: String?,
    val credentials: ImmichCredentials,
    val email: String? = null,
    /** Immich's user UUID when [id] is scoped to a server URL; older entries store it directly in [id]. */
    val userId: String? = null,
    val pinHash: ProfilePin? = null
) {
    /** The user's ID on their Immich server (for comparing against album owners, etc.). */
    val immichUserId: String get() = userId ?: id

    val hasPin: Boolean get() = pinHash != null

    /** True if this profile represents the same user on the same Immich server, including legacy IDs. */
    fun matchesAccount(serverUrl: String, immichUserId: String): Boolean =
        this.immichUserId == immichUserId &&
            canonicalServerKey(credentials.serverUrl) == canonicalServerKey(serverUrl)

    /** Host (and non-default port) for distinguishing profiles across different servers. */
    fun serverHost(): String? {
        val parsed = credentials.serverUrl.trim().toHttpUrlOrNull() ?: return null
        val isDefaultPort = (parsed.scheme == "http" && parsed.port == 80) ||
            (parsed.scheme == "https" && parsed.port == 443)
        return if (isDefaultPort) parsed.host else "${parsed.host}:${parsed.port}"
    }

    companion object {
        /** Scopes a local profile ID by server URL and Immich user ID so two servers can't collide. */
        fun idFor(serverUrl: String, userId: String): String = "${canonicalServerKey(serverUrl)}#$userId"

        internal fun canonicalServerKey(serverUrl: String): String {
            val trimmed = serverUrl.trim().trimEnd('/')
            val parsed = trimmed.toHttpUrlOrNull() ?: return trimmed
            return parsed.toString().trimEnd('/')
        }
    }
}
