package com.jagapathi.immichtv.ui.components

import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.focus.FocusRequester

/**
 * Requests focus if this requester is currently attached to the composition, returning whether
 * focus was granted and ignoring attachment races while screens or dialogs enter or leave.
 */
internal fun FocusRequester.tryRequestFocus(): Boolean =
    runCatching { requestFocus() }.getOrDefault(false)

/**
 * Requests focus, retrying once on the next frame if the first attempt fails (for example while a
 * dismissed Dialog window or newly composed node is finishing layout/attachment).
 */
internal suspend fun FocusRequester.requestFocusWithRetry(): Boolean {
    if (tryRequestFocus()) return true
    withFrameNanos { }
    return tryRequestFocus()
}
