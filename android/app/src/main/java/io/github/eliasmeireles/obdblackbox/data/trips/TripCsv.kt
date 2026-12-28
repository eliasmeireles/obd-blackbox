package io.github.eliasmeireles.obdblackbox.data.trips

import io.github.eliasmeireles.obdblackbox.domain.Signal
import io.github.eliasmeireles.obdblackbox.domain.SignalCodes
import io.github.eliasmeireles.obdblackbox.domain.trip.Trip
import io.github.eliasmeireles.obdblackbox.domain.trip.TripEvent
import io.github.eliasmeireles.obdblackbox.domain.trip.TripStats
import java.io.BufferedReader

/**
 * Reads the CSVs written by CsvFormat. Columns are found by name, so files from older versions (fewer columns) and
 * newer ones open too. A row that was cut or cannot be read is skipped.
 */
object TripCsv {
    fun read(reader: BufferedReader): Trip {
        val header = reader.readLine().orEmpty().split(',')
        val time = header.indexOf("epoch_ms")
        val fuelRate = header.indexOf("fuel_rate_lph_est")
        val event = header.indexOf("event")
        val columns = Signal.entries.mapNotNull { signal -> header.indexOf(signal.csvColumn).takeIf { it >= 0 }?.let { SignalColumn(signal, it) } }
        val speed = columns.firstOrNull { it.signal == Signal.SPEED }

        var times = LongArray(INITIAL_ROWS)
        var positions = LongArray(INITIAL_ROWS)
        var size = 0
        val events = mutableListOf<TripEvent>()
        var stats = TripStats()

        while (time >= 0) {
            val cells = (reader.readLine() ?: break).split(',')
            if (cells.size != header.size) continue
            val timestamp = cells[time].toLongOrNull()?.takeIf { it > 0 } ?: continue
            if (size == times.size) {
                times = times.copyOf(size * 2)
                positions = positions.copyOf(size * 2)
            }
            times[size] = timestamp
            if (size > 0) {
                val step = timestamp - times[size - 1]
                positions[size] = positions[size - 1] + if (step in 0..TripStats.TRIP_GAP_MS) step else 0
            }
            columns.forEach { it.set(size, cells[it.index]) }
            stats = stats.advance(timestamp, speed?.at(size), cells.getOrNull(fuelRate)?.toDoubleOrNull()?.takeIf { it.isFinite() })
            cells.getOrNull(event)?.takeIf { it.isNotBlank() }?.let { events.add(TripEvent(size, timestamp, it)) }
            size++
        }
        return Trip(
            times.copyOf(size), positions.copyOf(size),
            columns.filter { it.hasValues }.associate { it.signal to it.values(size) },
            events, stats,
        )
    }

    private class SignalColumn(val signal: Signal, val index: Int) {
        private var values = FloatArray(INITIAL_ROWS)
        var hasValues = false
            private set

        fun set(row: Int, cell: String) {
            if (row == values.size) values = values.copyOf(row * 2)
            val value = (cell.toFloatOrNull() ?: SignalCodes.code(signal, cell)?.toFloat())?.takeIf { it.isFinite() }
            values[row] = value ?: Float.NaN
            if (value != null) hasValues = true
        }

        fun at(row: Int): Double? = values[row].takeUnless { it.isNaN() }?.toDouble()

        fun values(size: Int): FloatArray = values.copyOf(size)
    }

    private const val INITIAL_ROWS = 4_096
}
