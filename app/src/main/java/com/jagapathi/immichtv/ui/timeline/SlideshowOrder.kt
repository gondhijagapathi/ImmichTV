package com.jagapathi.immichtv.ui.timeline

import kotlin.random.Random

/**
 * Tracks slide progression for TV slideshow mode in either sequential or shuffle order.
 *
 * In shuffle mode, each item in `0 until totalCount` is visited once before repeating, the same
 * item is never shown twice in a row when `totalCount > 1`, and a bounded history lets the user
 * step backward with D-pad Left to revisit recent slides.
 */
internal class SlideshowOrder(
    private val random: Random = Random.Default,
    private val maxHistorySize: Int = MAX_HISTORY_SIZE
) {
    private val history = ArrayList<Int>()
    private var historyCursor = -1
    private val visited = HashSet<Int>()

    /** Resets shuffle history and marks [startIndex] as the active slide. */
    fun reset(startIndex: Int) {
        history.clear()
        visited.clear()
        if (startIndex >= 0) {
            history.add(startIndex)
            historyCursor = 0
            visited.add(startIndex)
        } else {
            historyCursor = -1
        }
    }

    /** Records a manual navigation (e.g. from stack/timeline sync) when switching to [index]. */
    fun recordCurrent(index: Int) {
        if (index < 0) return
        if (historyCursor in history.indices && history[historyCursor] == index) {
            visited.add(index)
            return
        }
        // Drop any forward branch before appending the new slide.
        while (history.size > historyCursor + 1) {
            history.removeAt(history.lastIndex)
        }
        appendToHistory(index)
        visited.add(index)
    }

    /** Returns the next overall index in `0 until totalCount`, or null if [totalCount] <= 0. */
    fun nextIndex(currentIndex: Int, totalCount: Int, shuffle: Boolean): Int? {
        if (totalCount <= 0) return null
        if (totalCount == 1) return 0
        if (!shuffle) {
            val next = (currentIndex + 1).mod(totalCount)
            recordCurrent(next)
            return next
        }
        // If the user stepped backward in shuffle history, replay forward first.
        while (historyCursor + 1 < history.size) {
            historyCursor++
            val candidate = history[historyCursor]
            if (candidate in 0 until totalCount && candidate != currentIndex) {
                visited.add(candidate)
                return candidate
            }
        }
        visited.removeAll { it !in 0 until totalCount }
        if (currentIndex in 0 until totalCount) visited.add(currentIndex)
        if (visited.size >= totalCount) {
            visited.clear()
            if (currentIndex in 0 until totalCount) visited.add(currentIndex)
        }
        val picked = pickUnvisited(totalCount, exclude = currentIndex)
        visited.add(picked)
        appendToHistory(picked)
        return picked
    }

    /** Returns the previous overall index in `0 until totalCount`, or null if [totalCount] <= 0. */
    fun previousIndex(currentIndex: Int, totalCount: Int, shuffle: Boolean): Int? {
        if (totalCount <= 0) return null
        if (totalCount == 1) return 0
        if (!shuffle) {
            val prev = (currentIndex - 1).mod(totalCount)
            recordCurrent(prev)
            return prev
        }
        while (historyCursor > 0) {
            historyCursor--
            val candidate = history[historyCursor]
            if (candidate in 0 until totalCount && candidate != currentIndex) {
                return candidate
            }
        }
        // At the beginning of shuffle history, wrap sequentially and prepend it so Right returns to currentIndex.
        val fallback = (currentIndex - 1).mod(totalCount)
        visited.add(fallback)
        history.add(0, fallback)
        if (history.size > maxHistorySize) {
            history.removeAt(history.lastIndex)
        }
        historyCursor = 0
        return fallback
    }

    private fun pickUnvisited(totalCount: Int, exclude: Int): Int {
        // Fast rejection sampling when plenty of unvisited items remain.
        if (visited.size < totalCount / 2) {
            repeat(32) {
                val candidate = random.nextInt(totalCount)
                if (candidate != exclude && candidate !in visited) return candidate
            }
        }
        val remaining = ArrayList<Int>(totalCount - visited.size)
        for (i in 0 until totalCount) {
            if (i != exclude && i !in visited) remaining.add(i)
        }
        if (remaining.isNotEmpty()) {
            return remaining[random.nextInt(remaining.size)]
        }
        // Safety fallback if exclude was the only element left.
        val fallback = random.nextInt(totalCount - 1)
        return if (fallback >= exclude) fallback + 1 else fallback
    }

    private fun appendToHistory(index: Int) {
        history.add(index)
        if (history.size > maxHistorySize) {
            history.removeAt(0)
        }
        historyCursor = history.lastIndex
    }

    companion object {
        const val MAX_HISTORY_SIZE = 500
    }
}
