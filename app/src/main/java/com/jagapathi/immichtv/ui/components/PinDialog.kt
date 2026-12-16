package com.jagapathi.immichtv.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.tv.material3.ClickableSurfaceDefaults
import androidx.tv.material3.ExperimentalTvMaterial3Api
import androidx.tv.material3.Icon
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.OutlinedButton
import androidx.tv.material3.Surface
import androidx.tv.material3.SurfaceDefaults
import androidx.tv.material3.Text
import com.jagapathi.immichtv.R
import com.jagapathi.immichtv.data.PinVerificationResult
import com.jagapathi.immichtv.model.ProfilePin
import kotlinx.coroutines.delay

/** Holds the latest failed PIN attempt for a prompt; [version] ensures repeated errors still reset input. */
data class PinPromptError(
    val result: PinVerificationResult,
    val version: Int
)

/**
 * 4-digit PIN entry dialog built for a TV remote (3x4 D-pad keypad plus physical number keys).
 * Submits automatically when all 4 digits are entered.
 */
@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
fun PinEntryDialog(
    title: String,
    subtitle: String? = null,
    errorMessage: String? = null,
    errorVersion: Int = 0,
    isBusy: Boolean = false,
    lockoutSeconds: Int = 0,
    onLockoutExpired: (() -> Unit)? = null,
    onForgotPin: (() -> Unit)? = null,
    onDismiss: () -> Unit,
    onPinComplete: (String) -> Unit
) {
    var pin by remember(errorVersion) { mutableStateOf("") }
    var remainingLockout by remember(lockoutSeconds, errorVersion) { mutableIntStateOf(lockoutSeconds) }
    val currentOnLockoutExpired by rememberUpdatedState(onLockoutExpired)
    val firstDigitFocus = remember { FocusRequester() }
    val fallbackFocus = remember { FocusRequester() }
    val isLockedOut = remainingLockout > 0
    val keypadEnabled = !isBusy && !isLockedOut

    LaunchedEffect(remainingLockout) {
        if (remainingLockout > 0) {
            delay(1_000L)
            remainingLockout--
            if (remainingLockout == 0) currentOnLockoutExpired?.invoke()
        }
    }

    LaunchedEffect(isLockedOut, errorVersion, isBusy) {
        if (isBusy) return@LaunchedEffect
        runCatching {
            if (isLockedOut) fallbackFocus.requestFocus() else firstDigitFocus.requestFocus()
        }
    }

    fun appendDigit(digit: Char) {
        if (!keypadEnabled || pin.length >= ProfilePin.PIN_LENGTH) return
        val next = pin + digit
        pin = next
        if (next.length == ProfilePin.PIN_LENGTH) {
            onPinComplete(next)
        }
    }

    fun clearPin(moveFocusToKeypad: Boolean) {
        if (!keypadEnabled || pin.isEmpty()) return
        pin = ""
        if (moveFocusToKeypad) runCatching { firstDigitFocus.requestFocus() }
    }

    fun removeLastDigit(moveFocusWhenEmpty: Boolean = false) {
        if (!keypadEnabled || pin.isEmpty()) return
        val next = pin.dropLast(1)
        pin = next
        if (moveFocusWhenEmpty && next.isEmpty()) runCatching { firstDigitFocus.requestFocus() }
    }

    val displayedError = when {
        isLockedOut -> stringResource(R.string.pin_locked_out, remainingLockout)
        else -> errorMessage
    }

    Dialog(
        onDismissRequest = { if (!isBusy) onDismiss() },
        properties = DialogProperties(dismissOnBackPress = !isBusy, dismissOnClickOutside = !isBusy)
    ) {
        Surface(
            modifier = Modifier
                .width(380.dp)
                .wrapContentHeight()
                .onPreviewKeyEvent { event ->
                    val digit = event.key.toDigitOrNull()
                    when {
                        digit != null -> {
                            if (event.type == KeyEventType.KeyDown && event.nativeKeyEvent.repeatCount == 0) {
                                appendDigit(digit)
                            }
                            true
                        }
                        event.key == Key.Backspace || event.key == Key.Delete -> {
                            if (event.type == KeyEventType.KeyDown) removeLastDigit()
                            true
                        }
                        else -> false
                    }
                },
            shape = MaterialTheme.shapes.extraLarge,
            colors = SurfaceDefaults.colors(
                containerColor = MaterialTheme.colorScheme.surface,
                contentColor = MaterialTheme.colorScheme.onSurface
            )
        ) {
            Column(
                modifier = Modifier
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 24.dp, vertical = 20.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.headlineSmall,
                    textAlign = TextAlign.Center
                )
                if (!subtitle.isNullOrBlank()) {
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = subtitle,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = TextAlign.Center
                    )
                }

                Spacer(modifier = Modifier.height(16.dp))

                PinDots(
                    enteredCount = pin.length,
                    isError = displayedError != null && pin.isEmpty()
                )

                Spacer(modifier = Modifier.height(8.dp))

                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 24.dp),
                    contentAlignment = Alignment.Center
                ) {
                    when {
                        isBusy -> CircularProgressIndicator(
                            modifier = Modifier.size(20.dp),
                            strokeWidth = 2.dp
                        )
                        displayedError != null -> Text(
                            text = displayedError,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error,
                            textAlign = TextAlign.Center
                        )
                    }
                }

                Spacer(modifier = Modifier.height(12.dp))

                PinKeypad(
                    enabled = keypadEnabled,
                    canErase = keypadEnabled && pin.isNotEmpty(),
                    firstDigitFocus = firstDigitFocus,
                    onDigit = ::appendDigit,
                    onClear = { clearPin(moveFocusToKeypad = true) },
                    onBackspace = { removeLastDigit(moveFocusWhenEmpty = true) }
                )

                Spacer(modifier = Modifier.height(16.dp))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = if (onForgotPin != null) {
                        Arrangement.SpaceBetween
                    } else {
                        Arrangement.Center
                    },
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    if (onForgotPin != null) {
                        OutlinedButton(
                            onClick = onForgotPin,
                            enabled = !isBusy,
                            modifier = Modifier.focusRequester(fallbackFocus)
                        ) {
                            Text(stringResource(R.string.pin_forgot))
                        }
                    }
                    OutlinedButton(
                        onClick = onDismiss,
                        enabled = !isBusy,
                        modifier = if (onForgotPin == null) {
                            Modifier.focusRequester(fallbackFocus)
                        } else {
                            Modifier
                        }
                    ) {
                        Text(stringResource(R.string.cancel))
                    }
                }
            }
        }
    }
}

/**
 * Two-step dialog to choose and confirm a new 4-digit PIN. If confirmation doesn't match, it
 * clears the entry and asks the user to choose again.
 */
@Composable
fun SetPinDialog(
    profileName: String? = null,
    isBusy: Boolean = false,
    onDismiss: () -> Unit,
    onPinConfirmed: (String) -> Unit
) {
    var firstPin by remember { mutableStateOf<String?>(null) }
    var mismatch by remember { mutableStateOf(false) }
    var stepVersion by remember { mutableIntStateOf(0) }

    val isConfirming = firstPin != null
    val subtitle = when {
        isConfirming -> stringResource(R.string.pin_confirm_subtitle)
        !profileName.isNullOrBlank() -> profileName
        else -> stringResource(R.string.pin_create_subtitle)
    }

    PinEntryDialog(
        title = stringResource(if (isConfirming) R.string.pin_confirm_title else R.string.pin_create_title),
        subtitle = subtitle,
        errorMessage = if (mismatch) stringResource(R.string.pin_mismatch) else null,
        errorVersion = stepVersion,
        isBusy = isBusy,
        onDismiss = onDismiss,
        onPinComplete = { entered ->
            val expected = firstPin
            if (expected == null) {
                firstPin = entered
                mismatch = false
                stepVersion++
            } else if (entered == expected) {
                mismatch = false
                onPinConfirmed(entered)
            } else {
                firstPin = null
                mismatch = true
                stepVersion++
            }
        }
    )
}

@Composable
fun PinPromptError?.toMessage(): String? = when (val result = this?.result) {
    is PinVerificationResult.Incorrect -> pluralStringResource(
        R.plurals.pin_incorrect,
        result.attemptsRemaining,
        result.attemptsRemaining
    )
    is PinVerificationResult.LockedOut -> stringResource(R.string.pin_locked_out, result.remainingSeconds)
    PinVerificationResult.Verified, null -> null
}

fun PinPromptError?.lockoutSeconds(): Int =
    (this?.result as? PinVerificationResult.LockedOut)?.remainingSeconds ?: 0

@Composable
private fun PinDots(enteredCount: Int, isError: Boolean) {
    val activeColor = if (isError) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary
    val outlineColor = if (isError) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.border

    Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
        repeat(ProfilePin.PIN_LENGTH) { index ->
            val filled = index < enteredCount
            Box(
                modifier = Modifier
                    .size(14.dp)
                    .clip(CircleShape)
                    .background(if (filled) activeColor else Color.Transparent)
                    .border(BorderStroke(2.dp, if (filled) activeColor else outlineColor), CircleShape)
            )
        }
    }
}

@Composable
private fun PinKeypad(
    enabled: Boolean,
    canErase: Boolean,
    firstDigitFocus: FocusRequester,
    onDigit: (Char) -> Unit,
    onClear: () -> Unit,
    onBackspace: () -> Unit
) {
    val rows = listOf(
        listOf('1', '2', '3'),
        listOf('4', '5', '6'),
        listOf('7', '8', '9')
    )
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        rows.forEach { row ->
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                row.forEach { digit ->
                    KeypadButton(
                        enabled = enabled,
                        onClick = { onDigit(digit) },
                        modifier = if (digit == '1') Modifier.focusRequester(firstDigitFocus) else Modifier
                    ) {
                        Text(text = digit.toString(), style = MaterialTheme.typography.titleLarge)
                    }
                }
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            KeypadButton(enabled = canErase, onClick = onClear) {
                Text(text = stringResource(R.string.pin_clear), style = MaterialTheme.typography.labelLarge)
            }
            KeypadButton(enabled = enabled, onClick = { onDigit('0') }) {
                Text(text = "0", style = MaterialTheme.typography.titleLarge)
            }
            KeypadButton(enabled = canErase, onClick = onBackspace) {
                Icon(
                    painter = painterResource(R.drawable.ic_backspace),
                    contentDescription = stringResource(R.string.pin_backspace),
                    modifier = Modifier.size(22.dp)
                )
            }
        }
    }
}

@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
private fun KeypadButton(
    enabled: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit
) {
    Surface(
        onClick = onClick,
        enabled = enabled,
        shape = ClickableSurfaceDefaults.shape(RoundedCornerShape(12.dp)),
        scale = ClickableSurfaceDefaults.scale(focusedScale = 1.06f),
        colors = ClickableSurfaceDefaults.colors(
            containerColor = MaterialTheme.colorScheme.surfaceVariant,
            contentColor = MaterialTheme.colorScheme.onSurfaceVariant,
            focusedContainerColor = MaterialTheme.colorScheme.onSurface,
            focusedContentColor = MaterialTheme.colorScheme.inverseOnSurface,
            disabledContainerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.4f),
            disabledContentColor = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.4f)
        ),
        modifier = modifier.size(width = 88.dp, height = 46.dp)
    ) {
        Box(
            modifier = Modifier.size(width = 88.dp, height = 46.dp),
            contentAlignment = Alignment.Center
        ) {
            content()
        }
    }
}

private fun Key.toDigitOrNull(): Char? = when (this) {
    Key.Zero, Key.NumPad0 -> '0'
    Key.One, Key.NumPad1 -> '1'
    Key.Two, Key.NumPad2 -> '2'
    Key.Three, Key.NumPad3 -> '3'
    Key.Four, Key.NumPad4 -> '4'
    Key.Five, Key.NumPad5 -> '5'
    Key.Six, Key.NumPad6 -> '6'
    Key.Seven, Key.NumPad7 -> '7'
    Key.Eight, Key.NumPad8 -> '8'
    Key.Nine, Key.NumPad9 -> '9'
    else -> null
}
