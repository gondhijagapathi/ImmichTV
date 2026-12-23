package com.jagapathi.immichtv.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.OutputTransformation
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.tv.material3.Button
import androidx.tv.material3.ExperimentalTvMaterial3Api
import androidx.tv.material3.Icon
import androidx.tv.material3.IconButton
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.OutlinedButton
import androidx.tv.material3.Surface
import androidx.tv.material3.SurfaceDefaults
import androidx.tv.material3.Text
import com.jagapathi.immichtv.R
import com.jagapathi.immichtv.model.CustomHeader
import com.jagapathi.immichtv.network.CustomHeaderError
import com.jagapathi.immichtv.network.MAX_CUSTOM_HEADERS

/** Formats a [CustomHeaderError] into a localized message for display in the headers dialog. */
@Composable
fun CustomHeaderError.toMessage(): String = when (this) {
    CustomHeaderError.EmptyName -> stringResource(R.string.custom_headers_error_empty_name)
    CustomHeaderError.InvalidName -> stringResource(R.string.custom_headers_error_invalid_name)
    CustomHeaderError.ReservedName -> stringResource(R.string.custom_headers_error_reserved_name)
    CustomHeaderError.EmptyValue -> stringResource(R.string.custom_headers_error_empty_value)
    CustomHeaderError.InvalidValue -> stringResource(R.string.custom_headers_error_invalid_value)
    CustomHeaderError.DuplicateName -> stringResource(R.string.custom_headers_error_duplicate)
    CustomHeaderError.TooManyHeaders -> pluralStringResource(
        R.plurals.custom_headers_error_limit,
        MAX_CUSTOM_HEADERS,
        MAX_CUSTOM_HEADERS
    )
}

/**
 * TV-friendly dialog for managing per-profile custom HTTP headers (such as Cloudflare Access
 * service tokens). Existing values are always masked on screen so secrets aren't exposed.
 */
@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
fun CustomHeadersDialog(
    headers: List<CustomHeader>,
    onAddHeader: (name: String, value: String) -> CustomHeaderError?,
    onRemoveHeader: (name: String) -> Unit,
    onDismiss: () -> Unit
) {
    var name by remember { mutableStateOf("") }
    var value by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<CustomHeaderError?>(null) }
    val nameFocus = remember { FocusRequester() }
    val doneFocus = remember { FocusRequester() }
    var previousSize by remember { mutableIntStateOf(headers.size) }

    LaunchedEffect(Unit) {
        val target = if (headers.size < MAX_CUSTOM_HEADERS) nameFocus else doneFocus
        if (!target.tryRequestFocus()) {
            withFrameNanos { }
            target.tryRequestFocus()
        }
    }

    // Restore D-pad focus whenever removing a focused row or hitting MAX_CUSTOM_HEADERS removes
    // the currently focused control from composition.
    LaunchedEffect(headers.size) {
        if (headers.size == previousSize) return@LaunchedEffect
        val wasRemoved = headers.size < previousSize
        previousSize = headers.size
        when {
            headers.size >= MAX_CUSTOM_HEADERS -> {
                if (!doneFocus.tryRequestFocus()) {
                    withFrameNanos { }
                    doneFocus.tryRequestFocus()
                }
            }
            wasRemoved -> {
                withFrameNanos { }
                if (!nameFocus.tryRequestFocus()) {
                    doneFocus.tryRequestFocus()
                }
            }
        }
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            shape = RoundedCornerShape(16.dp),
            colors = SurfaceDefaults.colors(containerColor = MaterialTheme.colorScheme.surface),
            modifier = Modifier
                .widthIn(min = 480.dp, max = 640.dp)
                .padding(16.dp)
        ) {
            Column(modifier = Modifier.padding(horizontal = 24.dp, vertical = 20.dp)) {
                Text(
                    text = stringResource(R.string.custom_headers_title),
                    style = MaterialTheme.typography.headlineSmall
                )
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = stringResource(R.string.custom_headers_subtitle),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )

                Spacer(modifier = Modifier.height(12.dp))

                // Scrollable middle section keeps at most MAX_CUSTOM_HEADERS rows plus the input
                // fields reachable on 960x540dp TVs while pinning the action row in view below.
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f, fill = false)
                        .verticalScroll(rememberScrollState())
                ) {
                    if (headers.isEmpty()) {
                        Text(
                            text = stringResource(R.string.custom_headers_empty),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    } else {
                        Column(
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            headers.forEach { entry ->
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(vertical = 2.dp)
                                ) {
                                    Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
                                        Text(
                                            text = entry.name,
                                            style = MaterialTheme.typography.titleSmall,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        Text(
                                            text = MASKED_HEADER_VALUE,
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                    IconButton(
                                        onClick = {
                                            onRemoveHeader(entry.name)
                                            error = null
                                        }
                                    ) {
                                        Icon(
                                            painter = painterResource(R.drawable.ic_delete),
                                            contentDescription = stringResource(R.string.custom_headers_remove, entry.name),
                                            modifier = Modifier.size(20.dp)
                                        )
                                    }
                                }
                            }
                        }
                    }

                    if (headers.size < MAX_CUSTOM_HEADERS) {
                        Spacer(modifier = Modifier.height(12.dp))

                        TvTextField(
                            value = name,
                            onValueChange = {
                                name = it
                                error = null
                            },
                            label = stringResource(R.string.custom_headers_name),
                            placeholder = stringResource(R.string.custom_headers_name_placeholder),
                            keyboardOptions = KeyboardOptions(
                                autoCorrectEnabled = false,
                                keyboardType = KeyboardType.Ascii,
                                imeAction = ImeAction.Next
                            ),
                            modifier = Modifier.focusRequester(nameFocus)
                        )

                        Spacer(modifier = Modifier.height(10.dp))

                        TvTextField(
                            value = value,
                            onValueChange = {
                                value = it
                                error = null
                            },
                            label = stringResource(R.string.custom_headers_value),
                            outputTransformation = HeaderValueMaskTransformation,
                            keyboardOptions = KeyboardOptions(
                                autoCorrectEnabled = false,
                                keyboardType = KeyboardType.Password,
                                imeAction = ImeAction.Done
                            ),
                            hideKeyboardOnDone = true
                        )

                        error?.let { err ->
                            Spacer(modifier = Modifier.height(8.dp))
                            Text(
                                text = err.toMessage(),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.error
                            )
                        }
                    }
                }

                Spacer(modifier = Modifier.height(14.dp))

                Row(
                    horizontalArrangement = Arrangement.End,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    if (headers.size < MAX_CUSTOM_HEADERS) {
                        Button(
                            onClick = {
                                val validation = onAddHeader(name, value)
                                if (validation == null) {
                                    name = ""
                                    value = ""
                                    error = null
                                    if (headers.size + 1 < MAX_CUSTOM_HEADERS) {
                                        nameFocus.tryRequestFocus()
                                    }
                                } else {
                                    error = validation
                                }
                            }
                        ) {
                            Text(stringResource(R.string.custom_headers_add))
                        }
                        Spacer(modifier = Modifier.width(12.dp))
                    }
                    OutlinedButton(
                        onClick = onDismiss,
                        modifier = Modifier.focusRequester(doneFocus)
                    ) {
                        Text(stringResource(R.string.done))
                    }
                }
            }
        }
    }
}

private const val MASKED_HEADER_VALUE = "\u2022\u2022\u2022\u2022\u2022\u2022\u2022\u2022"

private val HeaderValueMaskTransformation = OutputTransformation {
    if (length > 0) replace(0, length, "\u2022".repeat(length))
}
