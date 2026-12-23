package com.jagapathi.immichtv.util

/**
 * Monotonic elapsed time in milliseconds (including device sleep via `SystemClock.elapsedRealtime`
 * in production), injectable so staleness checks can be tested deterministically on the JVM.
 */
fun interface MonotonicClock {
    fun elapsedRealtimeMillis(): Long

    companion object {
        /** How long a screen's data can sit before returning to it triggers a silent refresh. */
        const val STALE_REFRESH_MILLIS = 5 * 60 * 1000L
    }
}
