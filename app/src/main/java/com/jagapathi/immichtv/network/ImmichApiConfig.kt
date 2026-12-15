package com.jagapathi.immichtv.network

import com.jagapathi.immichtv.model.ImmichCredentials

interface ImmichApiConfig {
    val baseUrl: String?
    val accessToken: String?

    /** Atomic snapshot of the active server URL and token so a profile switch can't mix them. */
    val credentials: ImmichCredentials?
        get() {
            val url = baseUrl ?: return null
            val token = accessToken ?: return null
            return ImmichCredentials(url, token)
        }
}
