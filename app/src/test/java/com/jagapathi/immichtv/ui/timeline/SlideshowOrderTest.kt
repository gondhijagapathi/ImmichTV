package com.jagapathi.immichtv.ui.timeline

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Test
import kotlin.random.Random

class SlideshowOrderTest {

    @Test
    fun `sequential mode wraps cleanly in both directions`() {
        val order = SlideshowOrder(Random(1))
        order.reset(0)

        assertEquals(1, order.nextIndex(0, totalCount = 3, shuffle = false))
        assertEquals(2, order.nextIndex(1, totalCount = 3, shuffle = false))
        assertEquals(0, order.nextIndex(2, totalCount = 3, shuffle = false))
        assertEquals(2, order.previousIndex(0, totalCount = 3, shuffle = false))
        assertEquals(1, order.previousIndex(2, totalCount = 3, shuffle = false))
        assertNull(order.nextIndex(0, totalCount = 0, shuffle = false))
        assertEquals(0, order.nextIndex(0, totalCount = 1, shuffle = false))
    }

    @Test
    fun `shuffle mode visits every slide once before repeating and never repeats back to back`() {
        val order = SlideshowOrder(Random(42))
        val count = 12
        order.reset(3)
        val firstCycle = mutableListOf(3)
        var current = 3
        repeat(count - 1) {
            val next = order.nextIndex(current, totalCount = count, shuffle = true)!!
            assertNotEquals(current, next)
            firstCycle += next
            current = next
        }
        assertEquals((0 until count).toSet(), firstCycle.toSet())

        // Next slide starts a fresh cycle without repeating the last slide of the previous cycle.
        val nextCycleFirst = order.nextIndex(current, totalCount = count, shuffle = true)!!
        assertNotEquals(current, nextCycleFirst)
    }

    @Test
    fun `shuffle mode supports stepping backward and forward through recent history`() {
        val order = SlideshowOrder(Random(7))
        order.reset(0)
        val second = order.nextIndex(0, totalCount = 20, shuffle = true)!!
        val third = order.nextIndex(second, totalCount = 20, shuffle = true)!!

        // Stepping back replays exact prior slides.
        assertEquals(second, order.previousIndex(third, totalCount = 20, shuffle = true))
        assertEquals(0, order.previousIndex(second, totalCount = 20, shuffle = true))
        // Stepping forward replays forward history before picking new random items.
        assertEquals(second, order.nextIndex(0, totalCount = 20, shuffle = true))
        assertEquals(third, order.nextIndex(second, totalCount = 20, shuffle = true))
    }

    @Test
    fun `shuffle mode bounds history size for long sessions`() {
        val order = SlideshowOrder(Random(99), maxHistorySize = 5)
        order.reset(0)
        var current = 0
        repeat(30) {
            current = order.nextIndex(current, totalCount = 50, shuffle = true)!!
        }
        // Should still step back cleanly without throwing or repeating the current index.
        val prev = order.previousIndex(current, totalCount = 50, shuffle = true)!!
        assertNotEquals(current, prev)
    }

    @Test
    fun `shuffle previous at history start prepends fallback so next returns to starting slide`() {
        val order = SlideshowOrder(Random(11))
        order.reset(5)
        val wrapped = order.previousIndex(5, totalCount = 10, shuffle = true)
        assertEquals(4, wrapped)
        assertEquals(5, order.nextIndex(4, totalCount = 10, shuffle = true))
    }
}
