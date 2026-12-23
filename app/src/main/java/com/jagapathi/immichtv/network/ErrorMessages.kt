package com.jagapathi.immichtv.network

import com.jagapathi.immichtv.R
import com.jagapathi.immichtv.ui.components.UiText
import io.ktor.client.call.NoTransformationFoundException
import io.ktor.client.plugins.ClientRequestException
import io.ktor.client.plugins.HttpRequestTimeoutException
import io.ktor.client.plugins.RedirectResponseException
import io.ktor.client.plugins.ServerResponseException
import io.ktor.http.HttpStatusCode
import io.ktor.serialization.ContentConvertException
import kotlinx.serialization.SerializationException
import java.net.ConnectException
import java.net.NoRouteToHostException
import java.net.SocketException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import javax.net.ssl.SSLException

/** True when the server rejected the request with HTTP 401 (expired or revoked session). */
fun Throwable.isSessionExpired(): Boolean =
    this is ClientRequestException && response.status == HttpStatusCode.Unauthorized

/** Turns a failed Immich request into a message that makes sense on the TV screen. */
fun Throwable.toUserMessage(): UiText = when (this) {
    is ClientRequestException -> when (response.status.value) {
        401 -> UiText(R.string.error_session_expired)
        403 -> UiText(R.string.error_forbidden)
        404 -> UiText(R.string.error_server_not_found)
        else -> UiText(R.string.error_client_rejected, response.status.value)
    }
    is RedirectResponseException -> UiText(R.string.error_redirect, response.status.value)
    is ServerResponseException -> UiText(R.string.error_server, response.status.value)
    is UnknownHostException -> UiText(R.string.error_unknown_host)
    is SocketTimeoutException, is HttpRequestTimeoutException -> UiText(R.string.error_timeout)
    is ConnectException, is NoRouteToHostException -> UiText(R.string.error_connect)
    is SocketException -> UiText(R.string.error_connection_interrupted)
    is SSLException -> UiText(R.string.error_ssl)
    is NoTransformationFoundException, is ContentConvertException, is SerializationException ->
        UiText(R.string.error_unexpected_response)
    is IllegalArgumentException -> UiText(R.string.error_unexpected_response)
    else -> UiText(
        R.string.error_generic,
        localizedMessage?.takeIf { it.isNotBlank() } ?: javaClass.simpleName.ifEmpty { javaClass.name }
    )
}
