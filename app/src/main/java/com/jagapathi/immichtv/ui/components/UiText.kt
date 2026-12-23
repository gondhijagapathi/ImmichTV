package com.jagapathi.immichtv.ui.components

import android.content.res.Resources
import androidx.annotation.StringRes
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.ui.platform.LocalResources

/**
 * A user-facing string represented as an Android string resource and optional format arguments
 * (including nested [UiText] values), so ViewModels and network helpers stay testable on the JVM
 * without an Android [Resources] instance.
 */
@Immutable
class UiText(
    @param:StringRes @get:StringRes val resId: Int,
    vararg args: Any
) {
    val args: List<Any> = if (args.isEmpty()) emptyList() else args.toList()

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is UiText) return false
        return resId == other.resId && args == other.args
    }

    override fun hashCode(): Int = 31 * resId + args.hashCode()

    override fun toString(): String = "UiText(resId=$resId, args=$args)"
}

/** Resolves this [UiText] (and any nested [UiText] arguments) against the current Compose resources. */
@Composable
@ReadOnlyComposable
fun UiText.asString(): String = resolve(LocalResources.current)

/** Resolves this [UiText] (and any nested [UiText] arguments) using [resources]. */
fun UiText.resolve(resources: Resources): String = resolveWith(
    get = resources::getString,
    format = { id, formatArgs -> resources.getString(id, *formatArgs) }
)

/**
 * Resolves this [UiText] with separate 0-arg and formatted lookups so plain strings bypass
 * `String.format` (avoiding crashes on literal `%` characters) and recursive resolution stays
 * unit-testable on the JVM.
 */
internal fun UiText.resolveWith(
    get: (resId: Int) -> String,
    format: (resId: Int, formatArgs: Array<Any>) -> String
): String {
    if (args.isEmpty()) return get(resId)
    val resolved = Array<Any>(args.size) { i ->
        val arg = args[i]
        if (arg is UiText) arg.resolveWith(get, format) else arg
    }
    return format(resId, resolved)
}
