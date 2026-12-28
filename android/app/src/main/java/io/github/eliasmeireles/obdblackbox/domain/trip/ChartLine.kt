package io.github.eliasmeireles.obdblackbox.domain.trip

import io.github.eliasmeireles.obdblackbox.domain.Signal

/** A point of a chart line: [x] from 0 to 1 across the chart, [value] in the signal's unit. */
data class ChartPoint(val x: Float, val value: Float)

/**
 * Reduces a signal to what a chart [columns] pixels wide can show. Each column keeps its lowest and highest reading,
 * so a peak of a single reading is never lost. The line is split where the signal was not read for a while.
 */
fun Trip.chartLines(signal: Signal, rows: IntRange, columns: Int): List<List<ChartPoint>> {
    val values = signals[signal] ?: return emptyList()
    if (rows.isEmpty() || columns <= 0) return emptyList()
    val start = positions[rows.first]
    val width = (positions[rows.last] - start).coerceAtLeast(1)
    val lines = mutableListOf<List<ChartPoint>>()
    var line = mutableListOf<ChartPoint>()
    var column = -1
    var lowest = -1
    var highest = -1
    var previous = -1

    fun point(row: Int) = ChartPoint((positions[row] - start).toFloat() / width, values[row])
    fun endColumn() {
        if (lowest < 0) return
        line.add(point(minOf(lowest, highest)))
        if (lowest != highest) line.add(point(maxOf(lowest, highest)))
        lowest = -1
        highest = -1
    }
    fun endLine() {
        endColumn()
        if (line.isNotEmpty()) lines.add(line)
        line = mutableListOf()
    }

    for (row in rows) {
        if (values[row].isNaN()) continue
        if (previous >= 0 && times[row] - times[previous] > TripStats.MAX_GAP_MS) endLine()
        previous = row
        val at = ((positions[row] - start) * columns / width).toInt()
        if (at != column) {
            endColumn()
            column = at
        }
        if (lowest < 0 || values[row] < values[lowest]) lowest = row
        if (highest < 0 || values[row] > values[highest]) highest = row
    }
    endLine()
    return lines
}
