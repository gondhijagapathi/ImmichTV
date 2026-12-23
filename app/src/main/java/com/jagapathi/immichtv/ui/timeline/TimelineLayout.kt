package com.jagapathi.immichtv.ui.timeline

import androidx.compose.runtime.Immutable
import androidx.compose.runtime.Stable
import com.jagapathi.immichtv.ui.components.GridRows
import java.time.LocalDate
import java.time.YearMonth

/** One month of a timeline. [assets] stays null until the month has been loaded. */
@Immutable
data class TimelineMonth(
    /** The server's id for the month, passed back when loading its assets. */
    val bucket: String,
    val yearMonth: YearMonth,
    val count: Int,
    val assets: List<TimelineAsset>? = null
) {
    /** How many tiles the month takes: the real number once loaded, the server's count until then. */
    val size: Int get() = assets?.size ?: count.coerceAtLeast(0)
}

/** The [index]-th asset of the [month]-th month. */
@Immutable
data class AssetPosition(val month: Int, val index: Int)

/** A cell of the timeline grid. */
@Immutable
sealed interface TimelineItem {
    val key: String

    @Immutable
    data class MonthHeader(val yearMonth: YearMonth, override val key: String) : TimelineItem, TimelineRow

    @Immutable
    data class DayHeader(val date: LocalDate, override val key: String) : TimelineItem, TimelineRow

    /** A photo, or a placeholder while its month loads ([asset] is null). */
    @Immutable
    data class Tile(val position: AssetPosition, val asset: TimelineAsset?, override val key: String) : TimelineItem
}

/** A row of the timeline grid: a month's or a day's header, or a [TileRow]. */
@Immutable
sealed interface TimelineRow {
    val key: String
}

/** Up to a row's worth of one day's tiles, or of the placeholders of a month that hasn't loaded. */
@Immutable
data class TileRow(val tiles: List<TimelineItem.Tile>, override val key: String) : TimelineRow

/**
 * Lays the months out as a grid [columns] wide: a header per month, a header per day once the
 * month is loaded, and a tile per asset. Every header starts a new row, so a day's photos, or a
 * month's until it has loaded, start in the first column.
 *
 * The grid is listed both cell by cell ([items]) and row by row ([rows]). The timeline shows it a
 * row at a time, which is much cheaper to scroll than a lazy grid of single photos. Unloaded months
 * are represented purely by their count and bucket id so opening a library with tens of thousands
 * of photos does not allocate placeholder tile objects, keys, or offset arrays up front.
 *
 * Tile keys depend only on the asset's position, so a placeholder turns into its photo in place
 * when the month finishes loading.
 */
@Stable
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

    /**
     * Normalized vertical start position (0..1) of each month on the scrubber rail. Reused from
     * [previous] when month sizes did not change so loading a month won't redraw the rail or labels.
     */
    val monthTops: FloatArray

    private val cachedGridRows: GridRows<AssetPosition> by lazy {
        GridRows(
            columns = columns,
            itemCount = totalItems,
            cellAt = ::tilePositionAt,
            indexOf = ::itemIndexOf,
            runStartAt = ::runStartOf
        )
    }

    init {
        val canReuse = previous != null && previous.columns == columns && previous.months.size == months.size
        var sameMonthSizes = previous != null && previous.months.size == months.size
        var itemOffset = 0
        var rowOffset = 0
        var total = 0
        slices = Array(months.size) { m ->
            val month = months[m]
            monthItems[m] = itemOffset
            monthRows[m] = rowOffset
            assetsBefore[m] = total
            if (sameMonthSizes && previous!!.months[m].size != month.size) {
                sameMonthSizes = false
            }
            val slice = if (canReuse && previous.months[m].sameContentAs(month)) {
                previous.slices[m]
            } else if (month.assets == null) {
                UnloadedMonthSlice(
                    monthIndex = m,
                    bucket = month.bucket,
                    monthHeader = TimelineItem.MonthHeader(month.yearMonth, "month:${month.bucket}"),
                    count = month.count.coerceAtLeast(0),
                    columns = columns
                )
            } else {
                buildLoadedSlice(m, month, columns)
            }
            itemOffset += slice.itemCount
            rowOffset += slice.rowCount
            total += month.size
            slice
        }
        totalItems = itemOffset
        totalRows = rowOffset
        assetCount = total

        monthTops = if (sameMonthSizes && previous != null) {
            previous.monthTops
        } else {
            val denom = total.coerceAtLeast(1).toFloat()
            FloatArray(months.size) { m -> assetsBefore[m] / denom }
        }

        items = object : AbstractList<TimelineItem>(), RandomAccess {
            override val size: Int get() = totalItems
            override fun get(index: Int): TimelineItem {
                if (index !in 0 until totalItems) throw IndexOutOfBoundsException("Index $index out of $totalItems")
                val m = indexBucket(monthItems, index)
                return slices[m].itemAt(index - monthItems[m])
            }
        }
        rows = object : AbstractList<TimelineRow>(), RandomAccess {
            override val size: Int get() = totalRows
            override fun get(index: Int): TimelineRow {
                if (index !in 0 until totalRows) throw IndexOutOfBoundsException("Index $index out of $totalRows")
                val m = indexBucket(monthRows, index)
                return slices[m].rowAt(index - monthRows[m])
            }
        }
    }

    /** Key of the row at [rowIndex], computed without materializing a [TileRow] for unloaded months. */
    fun rowKey(rowIndex: Int): String {
        val m = indexBucket(monthRows, rowIndex)
        return slices[m].rowKeyAt(rowIndex - monthRows[m])
    }

    /**
     * Recycling type for `LazyColumn`: month header (0), day header (1), full tile row (2), or
     * partial tile row (3). Keeping full rows separate avoids recycling a 1-tile row into a 7-tile row.
     */
    fun rowContentType(rowIndex: Int): Int {
        val m = indexBucket(monthRows, rowIndex)
        return slices[m].rowContentTypeAt(rowIndex - monthRows[m])
    }

    /** The row of the [month]-th month's header. */
    fun monthHeaderIndex(month: Int): Int = monthRows[month]

    /** The cell of the asset at [position], or null if there's no such asset (e.g. an empty month). */
    fun itemIndexOf(position: AssetPosition): Int? {
        val offset = slices.getOrNull(position.month)?.tileItemOffset(position.index) ?: return null
        return monthItems[position.month] + offset
    }

    /** The row of the asset at [position], or null if there's no such asset (e.g. an empty month). */
    fun rowIndexOf(position: AssetPosition): Int? {
        val offset = slices.getOrNull(position.month)?.tileRowOffset(position.index) ?: return null
        return monthRows[position.month] + offset
    }

    fun tileKey(position: AssetPosition): String = tileKey(months[position.month].bucket, position.index)

    /** The month that the row at [rowIndex] belongs to. */
    fun monthAt(rowIndex: Int): Int {
        if (months.isEmpty()) return 0
        return indexBucket(monthRows, rowIndex.coerceAtLeast(0))
    }

    /** How far through its month the row at [rowIndex] is, from 0 to 1. */
    fun progressInMonth(rowIndex: Int): Float {
        val month = monthAt(rowIndex)
        val start = monthRows.getOrElse(month) { return 0f }
        val end = monthRows.getOrElse(month + 1) { totalRows }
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

    /** Maps a 0-based overall asset index back to its [AssetPosition], or null if out of bounds. */
    fun positionAtOverallIndex(overallIndex: Int): AssetPosition? {
        if (overallIndex !in 0 until assetCount || months.isEmpty()) return null
        var month = indexBucket(assetsBefore, overallIndex).coerceAtLeast(0)
        while (month < months.size && months[month].size == 0) month++
        if (month >= months.size) return null
        val localIndex = overallIndex - assetsBefore[month]
        return if (localIndex in 0 until months[month].size) AssetPosition(month, localIndex) else null
    }

    /** Finds the tiles above and below each other, for moving focus up and down the grid. */
    internal fun gridRows(): GridRows<AssetPosition> = cachedGridRows

    private fun tilePositionAt(itemIndex: Int): AssetPosition? {
        val m = indexBucket(monthItems, itemIndex)
        return slices[m].tilePositionAt(itemIndex - monthItems[m])
    }

    private fun runStartOf(itemIndex: Int): Int {
        val m = indexBucket(monthItems, itemIndex)
        val monthStart = monthItems[m]
        return monthStart + slices[m].runStartAt(itemIndex - monthStart)
    }

    private sealed interface MonthSlice {
        val itemCount: Int
        val rowCount: Int
        fun itemAt(localIndex: Int): TimelineItem
        fun rowAt(localIndex: Int): TimelineRow
        fun rowKeyAt(localIndex: Int): String
        fun rowContentTypeAt(localIndex: Int): Int
        fun tilePositionAt(localIndex: Int): AssetPosition?
        fun tileItemOffset(assetIndex: Int): Int?
        fun tileRowOffset(assetIndex: Int): Int?
        fun runStartAt(localIndex: Int): Int
    }

    private class LoadedMonthSlice(
        private val items: List<TimelineItem>,
        private val rows: List<TimelineRow>,
        private val tileItemOffsets: IntArray,
        private val tileRowOffsets: IntArray,
        private val itemRunStarts: IntArray,
        private val columns: Int
    ) : MonthSlice {
        override val itemCount: Int get() = items.size
        override val rowCount: Int get() = rows.size
        override fun itemAt(localIndex: Int): TimelineItem = items[localIndex]
        override fun rowAt(localIndex: Int): TimelineRow = rows[localIndex]
        override fun rowKeyAt(localIndex: Int): String = rows[localIndex].key
        override fun rowContentTypeAt(localIndex: Int): Int = when (val row = rows[localIndex]) {
            is TimelineItem.MonthHeader -> CONTENT_TYPE_MONTH
            is TimelineItem.DayHeader -> CONTENT_TYPE_DAY
            is TileRow -> if (row.tiles.size == columns) CONTENT_TYPE_FULL_ROW else CONTENT_TYPE_PARTIAL_ROW
        }

        override fun tilePositionAt(localIndex: Int): AssetPosition? = (items[localIndex] as? TimelineItem.Tile)?.position
        override fun tileItemOffset(assetIndex: Int): Int? =
            if (assetIndex in tileItemOffsets.indices) tileItemOffsets[assetIndex] else null

        override fun tileRowOffset(assetIndex: Int): Int? =
            if (assetIndex in tileRowOffsets.indices) tileRowOffsets[assetIndex] else null

        override fun runStartAt(localIndex: Int): Int = itemRunStarts[localIndex]
    }

    private class UnloadedMonthSlice(
        private val monthIndex: Int,
        private val bucket: String,
        private val monthHeader: TimelineItem.MonthHeader,
        private val count: Int,
        private val columns: Int
    ) : MonthSlice {
        override val itemCount: Int = 1 + count
        override val rowCount: Int = if (count == 0) 1 else 1 + (count + columns - 1) / columns

        override fun itemAt(localIndex: Int): TimelineItem {
            if (localIndex == 0) return monthHeader
            val assetIndex = localIndex - 1
            return TimelineItem.Tile(AssetPosition(monthIndex, assetIndex), null, tileKey(bucket, assetIndex))
        }

        override fun rowAt(localIndex: Int): TimelineRow {
            if (localIndex == 0) return monthHeader
            val start = (localIndex - 1) * columns
            val size = minOf(columns, count - start)
            val tiles = ArrayList<TimelineItem.Tile>(size)
            for (offset in 0 until size) {
                val assetIndex = start + offset
                tiles.add(TimelineItem.Tile(AssetPosition(monthIndex, assetIndex), null, tileKey(bucket, assetIndex)))
            }
            return TileRow(tiles, "row:${tiles[0].key}")
        }

        override fun rowKeyAt(localIndex: Int): String =
            if (localIndex == 0) monthHeader.key else "row:asset:$bucket:${(localIndex - 1) * columns}"

        override fun rowContentTypeAt(localIndex: Int): Int = when {
            localIndex == 0 -> CONTENT_TYPE_MONTH
            count - (localIndex - 1) * columns >= columns -> CONTENT_TYPE_FULL_ROW
            else -> CONTENT_TYPE_PARTIAL_ROW
        }

        override fun tilePositionAt(localIndex: Int): AssetPosition? =
            if (localIndex in 1..count) AssetPosition(monthIndex, localIndex - 1) else null

        override fun tileItemOffset(assetIndex: Int): Int? =
            if (assetIndex in 0 until count) assetIndex + 1 else null

        override fun tileRowOffset(assetIndex: Int): Int? =
            if (assetIndex in 0 until count) 1 + assetIndex / columns else null

        override fun runStartAt(localIndex: Int): Int = if (localIndex > 0) 1 else 0
    }

    private companion object {
        const val CONTENT_TYPE_MONTH = 0
        const val CONTENT_TYPE_DAY = 1
        const val CONTENT_TYPE_FULL_ROW = 2
        const val CONTENT_TYPE_PARTIAL_ROW = 3

        fun tileKey(bucket: String, index: Int) = "asset:$bucket:$index"

        fun TimelineMonth.sameContentAs(other: TimelineMonth) =
            bucket == other.bucket && yearMonth == other.yearMonth && count == other.count && assets === other.assets

        fun indexBucket(starts: IntArray, index: Int): Int {
            val found = starts.binarySearch(index)
            return if (found >= 0) found else -found - 2
        }

        fun buildLoadedSlice(monthIndex: Int, month: TimelineMonth, columns: Int): LoadedMonthSlice {
            val assets = month.assets!!
            val bucket = month.bucket
            val cells = ArrayList<TimelineItem>(assets.size + 32)
            val lines = ArrayList<TimelineRow>(assets.size / columns + 32)
            val row = ArrayList<TimelineItem.Tile>(columns)
            val tileItemOffsets = IntArray(assets.size)
            val tileRowOffsets = IntArray(assets.size)

            fun endRow() {
                if (row.isEmpty()) return
                val rowIndex = lines.size
                for (k in 0 until row.size) tileRowOffsets[row[k].position.index] = rowIndex
                lines.add(TileRow(ArrayList(row), "row:${row[0].key}"))
                row.clear()
            }

            val monthHeader = TimelineItem.MonthHeader(month.yearMonth, "month:$bucket")
            cells.add(monthHeader)
            lines.add(monthHeader)

            var day: LocalDate? = null
            for (i in 0 until assets.size) {
                val asset = assets[i]
                val assetDay = asset.takenAt.toLocalDate()
                if (assetDay != day) {
                    day = assetDay
                    endRow()
                    // Include the asset index so mixed-timezone runs of the same date never share a LazyColumn key.
                    val dayHeader = TimelineItem.DayHeader(assetDay, "day:$bucket:$i")
                    cells.add(dayHeader)
                    lines.add(dayHeader)
                }
                tileItemOffsets[i] = cells.size
                val tile = TimelineItem.Tile(AssetPosition(monthIndex, i), asset, tileKey(bucket, i))
                cells.add(tile)
                row.add(tile)
                if (row.size == columns) endRow()
            }
            endRow()

            val itemRunStarts = IntArray(cells.size)
            var currentRunStart = 0
            for (i in 0 until cells.size) {
                if (cells[i] is TimelineItem.Tile) {
                    if (i > 0 && cells[i - 1] !is TimelineItem.Tile) currentRunStart = i
                    itemRunStarts[i] = currentRunStart
                } else {
                    itemRunStarts[i] = i
                }
            }
            return LoadedMonthSlice(cells, lines, tileItemOffsets, tileRowOffsets, itemRunStarts, columns)
        }
    }
}
