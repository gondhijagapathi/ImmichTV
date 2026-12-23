package com.jagapathi.immichtv.ui.components

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import com.jagapathi.immichtv.R
import java.text.NumberFormat

/** How many photos and videos there are, e.g. "1 item", "1,234 items", or "100+ items" when [hasMore]. */
@Composable
internal fun itemCount(count: Int, hasMore: Boolean = false): String {
    val locale = LocalConfiguration.current.locales[0]
    val numberFormat = remember(locale) { NumberFormat.getIntegerInstance(locale) }
    val formatted = numberFormat.format(count)
    return if (hasMore) {
        stringResource(R.string.item_count_at_least, formatted)
    } else {
        pluralStringResource(R.plurals.item_count, count, formatted)
    }
}
