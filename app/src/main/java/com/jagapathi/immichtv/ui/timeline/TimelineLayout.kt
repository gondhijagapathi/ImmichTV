package com.jagapathi.immichtv.ui.timeline

import com.jagapathi.immichtv.ui.components.GridRows
import java.time.LocalDate
import java.time.YearMonth

/** One month of a timeline. [assets] stays null until the month has been loaded. */
data class TimelineMonth(
    /** The server's id for the month, passed back when loading its assets. */
    val bucket: String,
    val yearMonth: YearMonth,
    val count: Int,
    val assets: List<TimelineAsset>? = null
) {
    /** How many tiles the month takes: the real number once loaded, the server's count until then. */
    val size: Int get() = assets?.size ?: count
}

/** The [index]-th asset of the [month]-th month. */
data class AssetPosition(val month: Int, val index: Int)

/** A cell of the timeline grid. */
sealed interface TimelineItem {
    val key: String

    data class MonthHeader(val yearMonth: YearMonth, override val key: String) : TimelineItem, TimelineRow

    data class DayHeader(val date: LocalDate, override val key: String) : TimelineItem, TimelineRow

    /** A photo, or a placeholder while its month loads ([asset] is null). */
    data class Tile(val position: AssetPosition, val asset: TimelineAsset?, override val key: String) : TimelineItem
}

/** A row of the timeline grid: a month's or a day's header, or a [TileRow]. */
sealed interface TimelineRow {
    val key: String
}

/** Up to a row's worth of one day's tiles, or of the placeholders of a month that hasn't loaded. */
data class TileRow(val tiles: List<TimelineItem.Tile>, override val key: String) : TimelineRow

/**
 * Lays the months out as a grid [columns] wide: a header per month, a header per day once the
 * month is loaded, and a tile per asset. Every header starts a new row, so a day's photos, or a
 * month's until it has loaded, start in the first column.
 *
 * The grid is listed both cell by cell ([items]) and row by row ([rows]). The timeline shows it a
 * row at a time, which is much cheaper to scroll than a lazy grid of single photos.
 *
 * Tile keys depend only on the asset's position, so a placeholder turns into its photo in place
 * when the month finishes loading.
 */
class TimelineLayout(
    val months: List<TimelineMonth>,
    val columns: Int,
    previous: TimelineLayout? = null
) {
    private val slices: Array<MonthSlice>
    private val monthItems = IntArray(months.size)
    private val monthRows = IntArray(months.size)
    private val assetsBefore = IntArray(months.size)
    private val totalItems: Int
    private val totalRows: Int

    val items: List<TimelineItem>
    val rows: List<TimelineRow>

    /** Number of assets on the whole timeline. */
    val assetCount: Int

    private val cachedGridRows: GridRows<AssetPosition> by lazy {
        GridRows(columns, items.size, cellAt = { (items[it] as? TimelineItem.Tile)?.position }, indexOf = ::itemIndexOf)
    }

    init {
        val canReuse = previous != null && previous.columns == columns && previous.months.size == months.size
        var itemOffset = 0
        var rowOffset = 0
        var total = 0
        slices = Array(months.size) { m ->
            val month = months[m]
            monthItems[m] = itemOffset
            monthRows[m] = rowOffset
            assetsBefore[m] = total
            val slice = if (canReuse && previous.months[m].sameContentAs(month)) {
                previous.slices[m]
            } else {
                buildSlice(m, month, columns)
            }
            itemOffset += slice.items.size
            rowOffset += slice.rows.size
            total += month.size
            slice
        }
        totalItems = itemOffset
        totalRows = rowOffset
        assetCount = total

        items = object : AbstractList<TimelineItem>(), RandomAccess {
            override val size: Int get() = totalItems
            override fun get(index: Int): TimelineItem {
                if (index !in 0 until totalItems) throw IndexOutOfBoundsException("Index $index out of $totalItems")
                val m = indexBucket(monthItems, index)
                return slices[m].items[index - monthItems[m]]
            }
        }
        rows = object : AbstractList<TimelineRow>(), RandomAccess {
            override val size: Int get() = totalRows
            override fun get(index: Int): TimelineRow {
                if (index !in 0 until totalRows) throw IndexOutOfBoundsException("Index $index out of $totalRows")
                val m = indexBucket(monthRows, index)
                return slices[m].rows[index - monthRows[m]]
            }
        }
    }

    /** The row of the [month]-th month's header. */
    fun monthHeaderIndex(month: Int): Int = monthRows[month]

    /** The cell of the asset at [position], or null if there's no such asset (e.g. an empty month). */
    fun itemIndexOf(position: AssetPosition): Int? {
        val offset = slices.getOrNull(position.month)?.tileItemOffsets?.getOrNull(position.index) ?: return null
        return monthItems[position.month] + offset
    }

    /** The row of the asset at [position], or null if there's no such asset (e.g. an empty month). */
    fun rowIndexOf(position: AssetPosition): Int? {
        val offset = slices.getOrNull(position.month)?.tileRowOffsets?.getOrNull(position.index) ?: return null
        return monthRows[position.month] + offset
    }

    fun tileKey(position: AssetPosition): String = tileKey(months[position.month], position.index)

    /** The month that the row at [rowIndex] belongs to. */
    fun monthAt(rowIndex: Int): Int {
        if (months.isEmpty()) return 0
        return indexBucket(monthRows, rowIndex.coerceAtLeast(0))
    }

    /** How far through its month the row at [rowIndex] is, from 0 to 1. */
    fun progressInMonth(rowIndex: Int): Float {
        val month = monthAt(rowIndex)
        val start = monthRows.getOrElse(month) { return 0f }
        val end = monthRows.getOrElse(month + 1) { rows.size }
        return ((rowIndex - start).toFloat() / (end - start)).coerceIn(0f, 1f)
    }

    fun assetAt(position: AssetPosition): TimelineAsset? =
        months.getOrNull(position.month)?.assets?.getOrNull(position.index)

    /**
     * Keeps [position] on the timeline if its month turned out smaller or empty once loaded.
     * When the month is empty, moves to the nearest non-empty asset if one exists.
     */
    fun coerce(position: AssetPosition): AssetPosition {
        if (months.isEmpty()) return position
        val monthIndex = position.month.coerceIn(months.indices)
        val size = months[monthIndex].size
        if (size > 0) return AssetPosition(monthIndex, position.index.coerceIn(0, size - 1))
        val inMonth = AssetPosition(monthIndex, 0)
        return positionAfter(inMonth) ?: positionBefore(inMonth) ?: inMonth
    }

    /** The next (older) asset, or null at the end of the timeline. */
    fun positionAfter(position: AssetPosition): AssetPosition? {
        if (position.month !in months.indices) return null
        val nextIndex = position.index.coerceAtLeast(-1) + 1
        if (nextIndex < months[position.month].size) return position.copy(index = nextIndex)
        val next = (position.month + 1 until months.size).firstOrNull { months[it].size > 0 } ?: return null
        return AssetPosition(next, 0)
    }

    /** The previous (newer) asset, or null at the start of the timeline. */
    fun positionBefore(position: AssetPosition): AssetPosition? {
        if (position.month !in months.indices) return null
        val previousIndex = position.index.coerceAtMost(months[position.month].size) - 1
        if (previousIndex >= 0) return position.copy(index = previousIndex)
        val previous = (position.month - 1 downTo 0).firstOrNull { months[it].size > 0 } ?: return null
        return AssetPosition(previous, months[previous].size - 1)
    }

    /** Where [position] falls on the whole timeline, counting from 0. */
    fun overallIndexOf(position: AssetPosition): Int = assetsBefore[position.month] + position.index

    /** Finds the tiles above and below each other, for moving focus up and down the grid. */
    internal fun gridRows(): GridRows<AssetPosition> = cachedGridRows

    private class MonthSlice(
        val items: List<TimelineItem>,
        val rows: List<TimelineRow>,
        val tileItemOffsets: IntArray,
        val tileRowOffsets: IntArray
    )

    private companion object {
        fun tileKey(month: TimelineMonth, index: Int) = "asset:${month.bucket}:$index"

        fun TimelineMonth.sameContentAs(other: TimelineMonth) =
            bucket == other.bucket && yearMonth == other.yearMonth && count == other.count && assets === other.assets

        fun indexBucket(starts: IntArray, index: Int): Int {
            val found = starts.binarySearch(index)
            return if (found >= 0) found else -found - 2
        }

        fun buildSlice(monthIndex: Int, month: TimelineMonth, columns: Int): MonthSlice {
            val cells = ArrayList<TimelineItem>(month.size + 1)
            val lines = ArrayList<TimelineRow>()
            val row = ArrayList<TimelineItem.Tile>(columns)
            val tileItemOffsets = IntArray(month.size)
            val tileRowOffsets = IntArray(month.size)

            fun endRow() {
                if (row.isEmpty()) return
                for (tile in row) tileRowOffsets[tile.position.index] = lines.size
                lines += TileRow(row.toList(), "row:${row[0].key}")
                row.clear()
            }

            val monthHeader = TimelineItem.MonthHeader(month.yearMonth, "month:${month.bucket}")
            cells += monthHeader
            lines += monthHeader

            var day: LocalDate? = null
            for (i in 0 until month.size) {
                val asset = month.assets?.get(i)
                val assetDay = asset?.takenAt?.toLocalDate()
                if (assetDay != null && assetDay != day) {
                    day = assetDay
                    endRow()
                    // Include the asset index so mixed-timezone runs of the same date never share a LazyColumn key.
                    val dayHeader = TimelineItem.DayHeader(assetDay, "day:${month.bucket}:$i")
                    cells += dayHeader
                    lines += dayHeader
                }
                tileItemOffsets[i] = cells.size
                val tile = TimelineItem.Tile(AssetPosition(monthIndex, i), asset, tileKey(month, i))
                cells += tile
                row += tile
                if (row.size == columns) endRow()
            }
            endRow()
            return MonthSlice(cells, lines, tileItemOffsets, tileRowOffsets)
        }
    }
}
