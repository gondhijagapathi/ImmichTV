package com.jagapathi.immichtv.ui.components

import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.OutputTransformation
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.material3.OutlinedTextField
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController

/**
 * A text field that can be focused with the D-pad without popping up the on-screen keyboard,
 * which would otherwise cover half the screen every time focus passes through. Pressing OK
 * starts editing, or reopens the keyboard if it was closed; dismissing the keyboard with Back,
 * pressing the keyboard's Next/Done/Search action, or moving focus away stops editing.
 *
 * Up and Down always move focus out of the field (hiding the keyboard), and Left/Right do the
 * same while not editing, so remotes never get trapped inside the text box.
 */
@Composable
fun TvTextField(
    value: String,
    onValueChange: (String) -> Unit,
    label: String,
    keyboardOptions: KeyboardOptions,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    placeholder: String? = null,
    outputTransformation: OutputTransformation? = null,
    hideKeyboardOnDone: Boolean = false,
    onKeyboardAction: (() -> Unit)? = null
) {
    val textFieldState = rememberTextFieldState(initialText = value)
    val currentValue by rememberUpdatedState(value)
    val currentOnValueChange by rememberUpdatedState(onValueChange)
    val currentOnKeyboardAction by rememberUpdatedState(onKeyboardAction)
    // Values emitted by user input that haven't echoed back through `value` yet; prevents
    // 1-frame-stale recompositions from overwriting rapid keystrokes or jumping the cursor.
    val pendingEmittedValues = remember { ArrayDeque<String>() }
    var isEditing by remember { mutableStateOf(false) }
    var sawImeVisible by remember { mutableStateOf(false) }
    val focusManager = LocalFocusManager.current
    val keyboardController = LocalSoftwareKeyboardController.current
    val imeVisible = WindowInsets.ime.getBottom(LocalDensity.current) > 0

    LaunchedEffect(textFieldState) {
        snapshotFlow { textFieldState.text.toString() }.collect { text ->
            if (text != currentValue) {
                if (pendingEmittedValues.size >= MAX_PENDING_EMITTED_VALUES) {
                    pendingEmittedValues.removeFirst()
                }
                pendingEmittedValues.addLast(text)
                currentOnValueChange(text)
            }
        }
    }
    LaunchedEffect(value) {
        val echoedIndex = pendingEmittedValues.indexOf(value)
        if (echoedIndex >= 0) {
            repeat(echoedIndex + 1) { pendingEmittedValues.removeFirst() }
            return@LaunchedEffect
        }
        pendingEmittedValues.clear()
        if (textFieldState.text.toString() != value) {
            textFieldState.setTextAndPlaceCursorAtEnd(value)
        }
    }
    LaunchedEffect(enabled) {
        if (!enabled) isEditing = false
    }
    LaunchedEffect(isEditing) {
        if (isEditing) {
            sawImeVisible = false
            keyboardController?.show()
        } else {
            sawImeVisible = false
        }
    }
    // When the user closes the on-screen keyboard with Back, focus stays on the field; exit
    // editing mode automatically so Left/Right D-pad navigation isn't trapped.
    LaunchedEffect(isEditing, imeVisible) {
        if (!isEditing) return@LaunchedEffect
        if (imeVisible) {
            sawImeVisible = true
        } else if (sawImeVisible) {
            isEditing = false
        }
    }

    OutlinedTextField(
        state = textFieldState,
        enabled = enabled,
        readOnly = !isEditing,
        label = { androidx.compose.material3.Text(label) },
        placeholder = placeholder?.let { { androidx.compose.material3.Text(it) } },
        modifier = modifier
            .fillMaxWidth()
            .onFocusChanged {
                if (!it.hasFocus && isEditing) {
                    isEditing = false
                    keyboardController?.hide()
                }
            }
            .onPreviewKeyEvent { event ->
                val isConfirm = event.key == Key.DirectionCenter || event.key == Key.Enter ||
                    event.key == Key.NumPadEnter
                val moveDirection = when (event.key) {
                    Key.DirectionUp -> FocusDirection.Up
                    Key.DirectionDown -> FocusDirection.Down
                    Key.DirectionLeft -> if (!isEditing) FocusDirection.Left else null
                    Key.DirectionRight -> if (!isEditing) FocusDirection.Right else null
                    else -> null
                }
                when {
                    moveDirection != null -> {
                        if (event.type == KeyEventType.KeyDown) {
                            if (isEditing) {
                                isEditing = false
                                keyboardController?.hide()
                            }
                            focusManager.moveFocus(moveDirection)
                        }
                        true
                    }
                    // For hardware keyboards where no soft IME opens, Back exits editing mode cleanly.
                    isEditing && event.key == Key.Back -> {
                        if (event.type == KeyEventType.KeyUp) {
                            isEditing = false
                            keyboardController?.hide()
                        }
                        true
                    }
                    !enabled && isConfirm -> true
                    !isEditing && isConfirm -> {
                        if (event.type == KeyEventType.KeyUp) isEditing = true
                        true
                    }
                    // Brings the keyboard back if focus remained in editing mode.
                    event.key == Key.DirectionCenter -> {
                        if (event.type == KeyEventType.KeyUp) keyboardController?.show()
                        true
                    }
                    else -> false
                }
            },
        lineLimits = TextFieldLineLimits.SingleLine,
        outputTransformation = outputTransformation,
        keyboardOptions = keyboardOptions,
        onKeyboardAction = {
            isEditing = false
            if (hideKeyboardOnDone) keyboardController?.hide()
            val action = currentOnKeyboardAction
            if (action != null) {
                action()
            } else {
                focusManager.moveFocus(FocusDirection.Down)
            }
        }
    )
}

private const val MAX_PENDING_EMITTED_VALUES = 64
