package io.github.eliasmeireles.obdblackbox.data.trips

import io.github.eliasmeireles.obdblackbox.ResourceTest
import io.github.eliasmeireles.obdblackbox.data.recording.CsvFormat
import io.github.eliasmeireles.obdblackbox.data.recording.TelemetryRow
import io.github.eliasmeireles.obdblackbox.domain.Signal
import io.github.eliasmeireles.obdblackbox.domain.events.RecordedEvent
import io.github.eliasmeireles.obdblackbox.domain.snapshot
import io.github.eliasmeireles.obdblackbox.domain.trip.Trip
import io.github.eliasmeireles.obdblackbox.domain.trip.chartLines
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TripCsvTest : ResourceTest() {
    private val format = CsvFormat()
    private fun read(text: String): Trip = TripCsv.read(text.reader().buffered())
    private fun line(at: Long, rpm: Double, speed: Double = 36.0, event: String? = null) =
        format.line(TelemetryRow(snapshot(Signal.RPM to rpm, Signal.SPEED to speed, at = at), 3.6, emptyList(), event?.let { RecordedEvent(it, at, false) }))
    private fun csv(vararg lines: String) = (listOf(format.header) + lines).joinToString("\n", postfix = "\n")

    @Test fun `reads what the recorder writes`() {
        val trip = read(csv(*Array(11) { line(T0 + it * 1_000L, 1_000.0 + it, event = if (it == 5) "marca_1" else null) }))
        assertEquals(setOf(Signal.RPM, Signal.SPEED), trip.signals.keys)
        assertEquals(10_000L, trip.durationMs)
        assertEquals(0.1, trip.stats.distanceKm, 1e-6)
        assertEquals(0.01, trip.stats.fuelUsedL, 1e-6)
        val event = trip.events.single()
        assertEquals("marca_1" to 5, event.label to event.row)
        val stats = trip.stats(Signal.RPM)!!
        assertEquals(1_000f, stats.min)
        assertEquals(1_005.0, stats.average, 1e-6)
        assertEquals(1_010f, stats.max)
        assertNull(trip.stats(Signal.MAP))
    }

    @Test fun `empty broken and cut files do not fail`() {
        assertTrue(read("").times.isEmpty())
        assertTrue(read("\u0000\u0001garbage\n,,,\n").times.isEmpty())
        assertTrue(read(csv()).times.isEmpty())
        val trip = read(csv(line(T0, 900.0), "x,y", "", line(T0 + 250, 910.0), line(T0 + 500, 920.0).take(45)))
        assertEquals(listOf(T0, T0 + 250), trip.times.toList())
        assertEquals(0L, read(csv(line(T0, 900.0))).durationMs)
    }

    @Test fun `older file with fewer columns and an unknown one opens`() {
        val trip = read("timestamp,epoch_ms,rpm,mixture,event\nx,$T0,800,closed_loop,\nx,${T0 + 1000},NaN,closed_loop,marca_1\n")
        assertEquals(setOf(Signal.RPM), trip.signals.keys)
        assertEquals(800f, trip.stats(Signal.RPM)!!.max)
        assertEquals(0.0, trip.stats.distanceKm, 0.0)
        assertEquals(1, trip.events.size)
    }

    @Test fun `states written by name are read back`() {
        val states = listOf(2.0, 2.0, 4.0, 2.0)
        val trip = read(csv(*Array(4) { format.line(TelemetryRow(snapshot(Signal.FUEL_SYSTEM to states[it], at = T0 + it * 1_000L), null, emptyList(), null)) }))
        assertEquals(listOf(2f to 0.75, 4f to 0.25), trip.shares(Signal.FUEL_SYSTEM))
    }

    @Test fun `long pauses are skipped but the readings stay in order`() {
        val day = 86_400_000L
        val trip = read(csv(line(T0, 900.0), line(T0 + 1_000, 900.0), line(T0 + day, 900.0, event = "marca_1"), line(T0 + day + 1_000, 900.0)))
        assertEquals(2_000L, trip.durationMs)
        assertEquals(listOf(2), trip.pauses)
        assertEquals(2..3, trip.around(trip.events.single()))
        assertEquals(2, trip.chartLines(Signal.RPM, trip.rows, 100).size)
    }

    @Test fun `event window holds thirty seconds to each side`() {
        val trip = read(csv(*Array(200) { line(T0 + it * 1_000L, 900.0, event = if (it == 100) "desligou_sozinho_1" else null) }))
        assertEquals(70..130, trip.around(trip.events.single()))
        assertEquals(100, trip.rowAt(0.5f, 70..130))
    }

    @Test fun `a peak of a single reading survives the reduction of a long trip`() {
        val trip = read(csv(*Array(24_000) { line(T0 + it * 250L, if (it == 12_345) 6_000.0 else if (it == 20_001) 0.0 else 1_500.0) }))
        val points = trip.chartLines(Signal.RPM, trip.rows, 300).single()
        assertTrue("${points.size} points", points.size <= 2 * 301)
        assertEquals(6_000f, points.maxOf { it.value })
        assertEquals(0f, points.minOf { it.value })
        assertEquals(12_345 / 23_999f, points.first { it.value == 6_000f }.x, 1e-4f)
        assertTrue(points.zipWithNext().all { (a, b) -> a.x <= b.x })
    }

    @Test fun `the line is split where the signal was not read`() {
        val trip = read(csv(line(T0, 900.0), line(T0 + 1_000, 910.0), line(T0 + 9_000, 920.0)))
        assertEquals(listOf(2, 1), trip.chartLines(Signal.RPM, trip.rows, 300).map { it.size })
    }

    private companion object { const val T0 = 1_762_461_612_000L }
}
