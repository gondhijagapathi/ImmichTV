package com.jagapathi.immichtv.ui.components

import androidx.compose.ui.focus.FocusRequester

/**
 * Requests focus if this requester is currently attached to the composition, returning whether
 * focus was granted and ignoring attachment races while screens or dialogs enter or leave.
 */
internal fun FocusRequester.tryRequestFocus(): Boolean =
    runCatching { requestFocus() }.getOrDefault(false)
