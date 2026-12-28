package io.github.eliasmeireles.obdblackbox.domain.trip

import io.github.eliasmeireles.obdblackbox.domain.Signal

/** An event found in a recorded trip; [row] is the reading that carries it. */
data class TripEvent(val row: Int, val timestampMs: Long, val label: String)

data class SignalStats(val min: Float, val average: Double, val max: Float)

/**
 * A recorded trip in memory. [positions] is the trip's own clock (ms since its start), which skips pauses longer
 * than [TripStats.TRIP_GAP_MS]: recordings made before trips were split hold several days in one file.
 */
class Trip(
    val times: LongArray,
    val positions: LongArray,
    /** One value per reading, NaN when missing. Only the signals the car answered. */
    val signals: Map<Signal, FloatArray>,
    val events: List<TripEvent>,
    val stats: TripStats,
) {
    val durationMs: Long get() = positions.lastOrNull() ?: 0

    val rows: IntRange get() = times.indices

    /** First reading after each skipped pause. */
    val pauses: List<Int> = (1 until times.size).filter { times[it] - times[it - 1] > TripStats.TRIP_GAP_MS }

    /** The readings up to [EVENT_WINDOW_MS] before and after an event, without crossing a skipped pause. */
    fun around(event: TripEvent): IntRange {
        fun near(row: Int) = kotlin.math.abs(times[row] - event.timestampMs) <= EVENT_WINDOW_MS
        var first = event.row
        while (first > 0 && near(first - 1)) first--
        var last = event.row
        while (last < times.lastIndex && near(last + 1)) last++
        return first..last
    }

    fun stats(signal: Signal, rows: IntRange = this.rows): SignalStats? {
        val values = signals[signal] ?: return null
        var min = Float.POSITIVE_INFINITY
        var max = Float.NEGATIVE_INFINITY
        var sum = 0.0
        var count = 0
        for (row in rows) {
            val value = values[row]
            if (value.isNaN()) continue
            if (value < min) min = value
            if (value > max) max = value
            sum += value
            count++
        }
        return if (count == 0) null else SignalStats(min, sum / count, max)
    }

    /** For a signal that is a code: the part of its readings (0 to 1) with each value, the most common first. */
    fun shares(signal: Signal, rows: IntRange = this.rows): List<Pair<Float, Double>> {
        val counts = rows.map { signals.getValue(signal)[it] }.filterNot { it.isNaN() }.groupingBy { it }.eachCount()
        val total = counts.values.sum()
        return counts.entries.sortedByDescending { it.value }.map { (value, count) -> value to count.toDouble() / total }
    }

    /** The reading shown at [fraction] (0 to 1) of the width of a chart of [rows]. */
    fun rowAt(fraction: Float, rows: IntRange = this.rows): Int {
        val target = positions[rows.first] + ((positions[rows.last] - positions[rows.first]) * fraction.toDouble()).toLong()
        val found = positions.binarySearch(target, rows.first, rows.last + 1)
        return if (found >= 0) found else (-found - 1).coerceIn(rows.first, rows.last)
    }

    companion object {
        const val EVENT_WINDOW_MS = 30_000L
    }
}
