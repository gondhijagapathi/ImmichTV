package com.jagapathi.immichtv.ui.timeline

import com.jagapathi.immichtv.ui.components.GridRows
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.YearMonth

class TimelineLayoutTest {

    private fun asset(id: String, day: Int, month: Int = 5) = TimelineAsset(
        id = id,
        takenAt = LocalDateTime.of(2024, month, day, 12, 0),
        isImage = true,
        isFavorite = false,
        duration = null,
        thumbhash = null,
        city = null,
        country = null
    )

    private val may = TimelineMonth(
        bucket = "2024-05-01",
        yearMonth = YearMonth.of(2024, 5),
        count = 3,
        assets = listOf(asset("a", 20), asset("b", 20), asset("c", 3))
    )
    private val april = TimelineMonth(bucket = "2024-04-01", yearMonth = YearMonth.of(2024, 4), count = 2)

    @Test
    fun `groups loaded months by day and shows placeholders for the rest`() {
        val layout = TimelineLayout(listOf(may, april), columns = 7)

        val cells = layout.items.map {
            when (it) {
                is TimelineItem.MonthHeader -> "month ${it.yearMonth}"
                is TimelineItem.DayHeader -> "day ${it.date}"
                is TimelineItem.Tile -> "tile ${it.asset?.id ?: "?"}"
            }
        }
        assertEquals(
            listOf(
                "month 2024-05", "day 2024-05-20", "tile a", "tile b", "day 2024-05-03", "tile c",
                "month 2024-04", "tile ?", "tile ?"
            ),
            cells
        )
        assertEquals(5, layout.assetCount)
        assertEquals(layout.items.size, layout.items.map { it.key }.toSet().size)
    }

    @Test
    fun `a placeholder keeps its key once its month loads`() {
        val before = TimelineLayout(listOf(may, april), columns = 7)
        val loadedApril = april.copy(assets = listOf(asset("d", 9, 4), asset("e", 1, 4)))
        val after = TimelineLayout(listOf(may, loadedApril), columns = 7)

        val position = AssetPosition(1, 1)
        assertEquals(before.tileKey(position), after.tileKey(position))
        assertNull((before.items[before.itemIndexOf(position)!!] as TimelineItem.Tile).asset)
        assertEquals("e", (after.items[after.itemIndexOf(position)!!] as TimelineItem.Tile).asset?.id)
    }

    @Test
    fun `finds the month of any row`() {
        val layout = TimelineLayout(listOf(may, april), columns = 7)

        // May's header, its two days' headers and rows, then April's header and row.
        assertEquals(7, layout.rows.size)
        assertEquals(0, layout.monthAt(-1))
        assertEquals(0, layout.monthAt(0))
        assertEquals(0, layout.monthAt(4))
        assertEquals(5, layout.monthHeaderIndex(1))
        assertEquals(1, layout.monthAt(layout.monthHeaderIndex(1)))
        assertEquals(1, layout.monthAt(layout.rows.lastIndex))
        assertEquals(1, layout.monthAt(1000))
        assertEquals(0f, layout.progressInMonth(0))
        assertTrue(layout.progressInMonth(4) in 0.5f..1f)
    }

    @Test
    fun `steps through assets across month boundaries`() {
        val layout = TimelineLayout(listOf(may, april), columns = 7)

        assertEquals(AssetPosition(1, 0), layout.positionAfter(AssetPosition(0, 2)))
        assertEquals(AssetPosition(0, 2), layout.positionBefore(AssetPosition(1, 0)))
        assertNull(layout.positionBefore(AssetPosition(0, 0)))
        assertNull(layout.positionAfter(AssetPosition(1, 1)))
        assertEquals(3, layout.overallIndexOf(AssetPosition(1, 0)))
        assertEquals(LocalDate.of(2024, 5, 3), layout.assetAt(AssetPosition(0, 2))?.takenAt?.toLocalDate())
    }

    @Test
    fun `skips months that came back empty`() {
        // e.g. everything in April was deleted between listing the months and loading them.
        val march = TimelineMonth("2024-03-01", YearMonth.of(2024, 3), 1, listOf(asset("f", 2, 3)))
        val layout = TimelineLayout(listOf(may, april.copy(assets = emptyList()), march), columns = 7)

        assertNull(layout.itemIndexOf(AssetPosition(1, 0)))
        assertEquals(AssetPosition(2, 0), layout.positionAfter(AssetPosition(0, 2)))
        assertEquals(AssetPosition(0, 2), layout.positionBefore(AssetPosition(2, 0)))
    }

    @Test
    fun `keeps positions inside months that turned out smaller`() {
        // The server counted two assets, but only one came back.
        val layout = TimelineLayout(listOf(may, april.copy(assets = listOf(asset("d", 9, 4)))), columns = 7)

        assertEquals(AssetPosition(1, 0), layout.coerce(AssetPosition(1, 1)))
        assertEquals(AssetPosition(0, 1), layout.coerce(AssetPosition(0, 1)))
    }

    @Test
    fun `gives distinct day header keys when local dates alternate across timezones`() {
        val mixed = TimelineMonth(
            bucket = "2024-05-01",
            yearMonth = YearMonth.of(2024, 5),
            count = 3,
            assets = listOf(asset("in-1", 20), asset("us-1", 19), asset("in-2", 20))
        )
        val layout = TimelineLayout(listOf(mixed), columns = 7)

        assertEquals(layout.items.size, layout.items.map { it.key }.toSet().size)
        assertEquals(layout.rows.size, layout.rows.map { it.key }.toSet().size)
    }

    @Test
    fun `moves out of an emptied month instead of spinning on nonexistent indices`() {
        val march = TimelineMonth("2024-03-01", YearMonth.of(2024, 3), 1, listOf(asset("f", 2, 3)))
        val layout = TimelineLayout(listOf(may, april.copy(assets = emptyList()), march), columns = 7)

        assertEquals(AssetPosition(2, 0), layout.coerce(AssetPosition(1, 5)))
        assertEquals(AssetPosition(0, 2), layout.positionBefore(AssetPosition(1, 5)))

        val trailingEmpty = TimelineLayout(listOf(may, april.copy(assets = emptyList())), columns = 7)
        assertEquals(AssetPosition(0, 2), trailingEmpty.coerce(AssetPosition(1, 0)))

        val allEmpty = TimelineLayout(listOf(april.copy(assets = emptyList())), columns = 7)
        assertEquals(AssetPosition(0, 0), allEmpty.coerce(AssetPosition(0, 3)))
        assertNull(allEmpty.positionBefore(AssetPosition(0, 3)))
        assertNull(allEmpty.positionAfter(AssetPosition(0, 0)))
    }

    @Test
    fun `incremental layout matches a fresh one and reuses unchanged months`() {
        val before = TimelineLayout(listOf(may, april), columns = 3)
        val loadedApril = april.copy(assets = listOf(asset("d", 9, 4), asset("e", 1, 4)))
        val incremental = TimelineLayout(listOf(may, loadedApril), columns = 3, previous = before)
        val fresh = TimelineLayout(listOf(may, loadedApril), columns = 3)

        assertEquals(fresh.items, incremental.items)
        assertEquals(fresh.rows, incremental.rows)
        assertEquals(fresh.assetCount, incremental.assetCount)
        assertSame(before.rows[0], incremental.rows[0])
        assertSame(before.rows[2], incremental.rows[2])
        assertEquals(fresh.rowIndexOf(AssetPosition(1, 1)), incremental.rowIndexOf(AssetPosition(1, 1)))
        assertEquals(fresh.itemIndexOf(AssetPosition(1, 1)), incremental.itemIndexOf(AssetPosition(1, 1)))
    }

    // In a grid 3 wide: June's days take rows of 3, 2, 1, 3 and 1 photos, unloaded July's photos rows of
    // 3 and 1, and March's day a row of 2. The emptied April has no rows.
    private fun photos(month: Int, vararg days: Pair<Int, Int>) =
        days.flatMap { (day, count) -> List(count) { asset("$month-$day-$it", day, month) } }

    private val gridLayout = TimelineLayout(
        listOf(
            TimelineMonth("2024-07-01", YearMonth.of(2024, 7), 4),
            TimelineMonth("2024-06-01", YearMonth.of(2024, 6), 10, photos(6, 20 to 5, 18 to 1, 10 to 4)),
            TimelineMonth("2024-04-01", YearMonth.of(2024, 4), 1, emptyList()),
            TimelineMonth("2024-03-01", YearMonth.of(2024, 3), 2, photos(3, 2 to 2))
        ),
        columns = 3
    )

    private val rows = gridLayout.gridRows()

    @Test
    fun `lists the grid a row at a time`() {
        val lines = gridLayout.rows.map { row ->
            when (row) {
                is TimelineItem.MonthHeader -> "month ${row.yearMonth}"
                is TimelineItem.DayHeader -> "day ${row.date}"
                is TileRow -> row.tiles.joinToString(prefix = "tiles ") { "${it.position.month}.${it.position.index}" }
            }
        }
        assertEquals(
            listOf(
                "month 2024-07", "tiles 0.0, 0.1, 0.2", "tiles 0.3",
                "month 2024-06", "day 2024-06-20", "tiles 1.0, 1.1, 1.2", "tiles 1.3, 1.4",
                "day 2024-06-18", "tiles 1.5", "day 2024-06-10", "tiles 1.6, 1.7, 1.8", "tiles 1.9",
                "month 2024-04",
                "month 2024-03", "day 2024-03-02", "tiles 3.0, 3.1"
            ),
            lines
        )
        assertEquals(lines.size, gridLayout.rows.map { it.key }.toSet().size)
    }

    @Test
    fun `finds the row of every asset`() {
        gridLayout.rows.forEachIndexed { index, row ->
            if (row !is TileRow) return@forEachIndexed
            row.tiles.forEachIndexed { column, tile ->
                assertEquals(index, gridLayout.rowIndexOf(tile.position))
                // The rows match the ones that moving focus up and down goes by.
                assertEquals(column, rows.columnOf(tile.position))
            }
        }
        assertNull(gridLayout.rowIndexOf(AssetPosition(2, 0)))
    }

    private fun walk(from: AssetPosition, column: Int, step: GridRows<AssetPosition>.(AssetPosition, Int) -> AssetPosition?) =
        generateSequence(from) { rows.step(it, column) }.toList()

    @Test
    fun `finds the column of an asset when days start new rows`() {
        assertEquals(2, rows.columnOf(AssetPosition(0, 2)))
        assertEquals(0, rows.columnOf(AssetPosition(0, 3)))
        assertEquals(1, rows.columnOf(AssetPosition(1, 4)))
        assertEquals(0, rows.columnOf(AssetPosition(1, 5)))
        assertEquals(1, rows.columnOf(AssetPosition(1, 7)))
        assertEquals(0, rows.columnOf(AssetPosition(1, 9)))
    }

    @Test
    fun `moving down keeps the column past shorter rows`() {
        assertEquals(
            listOf(
                AssetPosition(0, 2), AssetPosition(0, 3), // July's second row has one photo.
                AssetPosition(1, 2), AssetPosition(1, 4), AssetPosition(1, 5), // June's rows of 3, 2 and 1.
                AssetPosition(1, 8), AssetPosition(1, 9),
                AssetPosition(3, 1) // Past the emptied April.
            ),
            walk(AssetPosition(0, 2), column = 2, step = GridRows<AssetPosition>::below)
        )
    }

    @Test
    fun `moving up keeps the column past shorter rows`() {
        assertEquals(
            listOf(
                AssetPosition(3, 1),
                AssetPosition(1, 9), AssetPosition(1, 8), AssetPosition(1, 5), AssetPosition(1, 4), AssetPosition(1, 2),
                AssetPosition(0, 3), AssetPosition(0, 2)
            ),
            walk(AssetPosition(3, 1), column = 2, step = GridRows<AssetPosition>::above)
        )
    }

    @Test
    fun `moves straight up and down in the first column`() {
        assertEquals(
            listOf(AssetPosition(0, 0), AssetPosition(0, 3), AssetPosition(1, 0), AssetPosition(1, 3)),
            walk(AssetPosition(0, 0), column = 0, step = GridRows<AssetPosition>::below).take(4)
        )
        assertEquals(
            listOf(AssetPosition(1, 3), AssetPosition(1, 0), AssetPosition(0, 3), AssetPosition(0, 0)),
            walk(AssetPosition(1, 3), column = 0, step = GridRows<AssetPosition>::above)
        )
    }

    @Test
    fun `rowKey, rowContentType, and monthTops stay consistent across lazy unloaded and loaded months`() {
        for (i in gridLayout.rows.indices) {
            val row = gridLayout.rows[i]
            assertEquals(row.key, gridLayout.rowKey(i))
            val expectedType = when (row) {
                is TimelineItem.MonthHeader -> 0
                is TimelineItem.DayHeader -> 1
                is TileRow -> if (row.tiles.size == 3) 2 else 3
            }
            assertEquals(expectedType, gridLayout.rowContentType(i))
        }

        val before = TimelineLayout(listOf(may, april), columns = 7)
        val sameCount = TimelineLayout(
            listOf(may, april.copy(assets = listOf(asset("d", 9, 4), asset("e", 1, 4)))),
            columns = 7,
            previous = before
        )
        assertSame(before.monthTops, sameCount.monthTops)

        val changedCount = TimelineLayout(
            listOf(may, april.copy(assets = listOf(asset("d", 9, 4)))),
            columns = 7,
            previous = before
        )
        assertTrue(before.monthTops !== changedCount.monthTops)
        assertEquals(0f, changedCount.monthTops[0], 0f)
        assertEquals(3f / 4f, changedCount.monthTops[1], 1e-6f)
    }

    @Test
    fun `handles large unloaded libraries without materializing tiles`() {
        val hugeMonths = List(100) { m ->
            val ym = YearMonth.of(2026, 12).minusMonths(m.toLong())
            TimelineMonth(bucket = "$ym-01", yearMonth = ym, count = 1_000)
        }
        val layout = TimelineLayout(hugeMonths, columns = 7)
        assertEquals(100_000, layout.assetCount)
        assertEquals("row:asset:2026-12-01:994", layout.rowKey(143))
        assertEquals(3, layout.rowContentType(143)) // 1000 - 142*7 = 6 < 7
        assertEquals(2, layout.rowContentType(142))

        val lastInFirstMonth = AssetPosition(0, 999)
        assertEquals(5, layout.gridRows().columnOf(lastInFirstMonth))
        assertEquals(AssetPosition(0, 992), layout.gridRows().above(lastInFirstMonth, 5))
        assertEquals(AssetPosition(1, 5), layout.gridRows().below(lastInFirstMonth, 5))
    }

    @Test
    fun `clamps negative unloaded counts consistently`() {
        val negative = TimelineMonth(bucket = "2024-06-01", yearMonth = YearMonth.of(2024, 6), count = -5)
        assertEquals(0, negative.size)
        val layout = TimelineLayout(listOf(negative, may), columns = 7)
        assertEquals(may.size, layout.assetCount)
        assertEquals(AssetPosition(1, 0), layout.coerce(AssetPosition(0, 0)))
        assertEquals(0f, layout.monthTops[1], 0f)
    }

    @Test
    fun `positionAtOverallIndex maps every overall index cleanly across empty and non-empty months`() {
        val empty1 = TimelineMonth("2024-07-01", YearMonth.of(2024, 7), count = 0, assets = emptyList())
        val empty2 = TimelineMonth("2024-04-15", YearMonth.of(2024, 4), count = 0, assets = emptyList())
        val empty3 = TimelineMonth("2024-03-01", YearMonth.of(2024, 3), count = 0, assets = emptyList())
        val layout = TimelineLayout(listOf(empty1, may, empty2, april, empty3), columns = 7)

        assertEquals(may.size + april.size, layout.assetCount)
        assertEquals(null, layout.positionAtOverallIndex(-1))
        assertEquals(null, layout.positionAtOverallIndex(layout.assetCount))
        for (i in 0 until layout.assetCount) {
            val pos = layout.positionAtOverallIndex(i)
            assertTrue("Expected non-null position for $i", pos != null)
            assertEquals(i, layout.overallIndexOf(pos!!))
        }
        assertEquals(AssetPosition(1, 0), layout.positionAtOverallIndex(0))
        assertEquals(AssetPosition(3, 0), layout.positionAtOverallIndex(may.size))
    }
}
