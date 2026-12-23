package com.jagapathi.immichtv.network

import com.jagapathi.immichtv.model.CustomHeader

/** Validation errors for user-configured custom HTTP headers (e.g. Cloudflare Access / proxy auth). */
enum class CustomHeaderError {
    EmptyName,
    InvalidName,
    ReservedName,
    EmptyValue,
    InvalidValue,
    DuplicateName,
    TooManyHeaders
}

const val MAX_CUSTOM_HEADERS = 10
const val MAX_HEADER_NAME_LENGTH = 128
const val MAX_HEADER_VALUE_LENGTH = 4096

/**
 * Headers managed by ImmichTV's HTTP/auth stack or hop-by-hop framing that must never be
 * overridden by user-defined custom headers.
 */
private val RESERVED_HEADER_NAMES = setOf(
    "authorization",
    "x-api-key",
    "host",
    "content-length",
    "content-type",
    "transfer-encoding",
    "connection",
    "keep-alive",
    "proxy-authenticate",
    "proxy-authorization",
    "proxy-connection",
    "te",
    "trailer",
    "upgrade"
)

/** RFC 7230 token check for HTTP header field names, matching OkHttp's header name restrictions. */
fun isValidHeaderName(name: String): Boolean {
    if (name.isEmpty() || name.length > MAX_HEADER_NAME_LENGTH) return false
    for (ch in name) {
        val valid = (ch in 'A'..'Z') ||
            (ch in 'a'..'z') ||
            (ch in '0'..'9') ||
            ch in "!#\$%&'*+-.^_`|~"
        if (!valid) return false
    }
    return true
}

/** Matches OkHttp's `Headers.checkValue`: printable ASCII (`0x20..0x7E`) and horizontal tab only. */
fun isValidHeaderValue(value: String): Boolean {
    if (value.isEmpty() || value.length > MAX_HEADER_VALUE_LENGTH) return false
    for (ch in value) {
        val code = ch.code
        if (code != 0x09 && code !in 0x20..0x7E) return false
    }
    return true
}

fun isReservedHeaderName(name: String): Boolean = name.trim().lowercase() in RESERVED_HEADER_NAMES

/**
 * Validates a candidate custom header name/value pair before adding it to a profile or auth request.
 * Returns null if valid.
 */
fun validateCustomHeader(
    rawName: String,
    rawValue: String,
    existingNames: Collection<String> = emptyList(),
    maxCount: Int = MAX_CUSTOM_HEADERS
): CustomHeaderError? {
    val name = rawName.trim()
    val value = rawValue.trim()
    if (name.isEmpty()) return CustomHeaderError.EmptyName
    if (!isValidHeaderName(name)) return CustomHeaderError.InvalidName
    if (isReservedHeaderName(name)) return CustomHeaderError.ReservedName
    if (value.isEmpty()) return CustomHeaderError.EmptyValue
    if (!isValidHeaderValue(value)) return CustomHeaderError.InvalidValue
    if (existingNames.any { it.equals(name, ignoreCase = true) }) return CustomHeaderError.DuplicateName
    if (existingNames.size >= maxCount) return CustomHeaderError.TooManyHeaders
    return null
}

/**
 * Defensively normalizes and filters a list of custom headers so invalid, reserved, or duplicate
 * entries (e.g. from QR pairing payloads or future migrations) can never crash OkHttp/Ktor.
 */
fun sanitizeCustomHeaders(headers: List<CustomHeader>): List<CustomHeader> {
    if (headers.isEmpty()) return emptyList()
    val byLowerName = LinkedHashMap<String, CustomHeader>()
    for (entry in headers) {
        val name = entry.name.trim()
        val value = entry.value.trim()
        if (!isValidHeaderName(name) || isReservedHeaderName(name) || !isValidHeaderValue(value)) {
            continue
        }
        val key = name.lowercase()
        if (key !in byLowerName && byLowerName.size >= MAX_CUSTOM_HEADERS) {
            continue
        }
        byLowerName[key] = CustomHeader(name = name, value = value)
    }
    return byLowerName.values.toList()
}
