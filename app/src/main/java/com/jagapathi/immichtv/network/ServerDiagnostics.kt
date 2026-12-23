package com.jagapathi.immichtv.network

import com.jagapathi.immichtv.R
import com.jagapathi.immichtv.model.AuthMethod
import com.jagapathi.immichtv.model.UserProfile
import com.jagapathi.immichtv.ui.components.UiText
import com.jagapathi.immichtv.util.MonotonicClock
import kotlinx.coroutines.CancellationException
import javax.inject.Inject
import javax.inject.Singleton

/** Outcome of running a live connection & auth diagnostic against the active Immich server. */
data class ConnectionDiagnosticsResult(
    val reachable: Boolean,
    val latencyMs: Long? = null,
    val serverVersion: String? = null,
    val authenticatedUser: String? = null,
    val authMethod: AuthMethod = AuthMethod.SessionToken,
    val errorMessage: UiText? = null
)

/**
 * Runs a read-only 3-step check against the active profile's Immich server:
 * 1. `GET /api/server/ping` (reachability + latency)
 * 2. `GET /api/server/version` (with `/api/server/about` fallback)
 * 3. `GET /api/users/me` (validates session token or API key + custom headers)
 */
@Singleton
class ServerDiagnosticsRunner @Inject constructor(
    private val apiService: ImmichApiService,
    private val clock: MonotonicClock
) {
    suspend fun run(profile: UserProfile): ConnectionDiagnosticsResult {
        val creds = profile.credentials
        val startMs = clock.elapsedRealtimeMillis()
        val pong = try {
            apiService.pingServer(creds.serverUrl, creds.customHeaders)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            return ConnectionDiagnosticsResult(
                reachable = false,
                authMethod = creds.authMethod,
                errorMessage = e.toUserMessage()
            )
        }
        val latencyMs = (clock.elapsedRealtimeMillis() - startMs).coerceAtLeast(0L)
        if (!pong) {
            return ConnectionDiagnosticsResult(
                reachable = false,
                latencyMs = latencyMs,
                authMethod = creds.authMethod,
                errorMessage = UiText(R.string.error_unexpected_response)
            )
        }

        val version = try {
            apiService.getServerVersion(creds.serverUrl, creds.customHeaders).formatted()
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            try {
                apiService.getServerAbout(creds).version.trim().takeIf { it.isNotEmpty() }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                null
            }
        }

        return try {
            val user = apiService.getUserMe(credentials = creds)
            val label = user.name?.ifBlank { null } ?: user.email?.ifBlank { null } ?: profile.name
            ConnectionDiagnosticsResult(
                reachable = true,
                latencyMs = latencyMs,
                serverVersion = version,
                authenticatedUser = label,
                authMethod = creds.authMethod
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            ConnectionDiagnosticsResult(
                reachable = true,
                latencyMs = latencyMs,
                serverVersion = version,
                authenticatedUser = null,
                authMethod = creds.authMethod,
                errorMessage = e.toUserMessage()
            )
        }
    }
}
