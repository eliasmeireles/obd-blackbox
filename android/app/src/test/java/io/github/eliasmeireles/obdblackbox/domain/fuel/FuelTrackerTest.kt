package io.github.eliasmeireles.obdblackbox.domain.fuel

import io.github.eliasmeireles.obdblackbox.ResourceTest
import io.github.eliasmeireles.obdblackbox.domain.Signal
import io.github.eliasmeireles.obdblackbox.domain.snapshot
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class FuelTrackerTest : ResourceTest() {
    private var history = emptyList<FuelUsage>()
    private var saved = FuelAdjustment()
    private val historyStore = object : FuelHistoryStore {
        override fun load() = history
        override fun save(usage: List<FuelUsage>) { history = usage }
    }
    private val adjustmentStore = object : FuelAdjustmentStore {
        override fun load() = saved
        override fun save(adjustment: FuelAdjustment) { saved = adjustment }
    }
    private var clock = 0L

    private fun tracker(fuel: FuelType = FuelType.FLEX) = FuelTracker(FuelEstimator(EngineSpec(1.8), fuel), 50.0, historyStore, adjustmentStore)

    private fun FuelTracker.drive(km: Int, vararg extra: Pair<Signal, Double>): FuelReading {
        lateinit var last: FuelReading
        repeat(km * 36 + 1) {
            last = advance(snapshot(Signal.RPM to 2200.0, Signal.MAP to 65.0, Signal.INTAKE_TEMP to 35.0, Signal.SPEED to 100.0, *extra, at = clock))
            clock += 1_000
        }
        clock += 60_000
        return last
    }

    @Test fun `two full tanks adjust the estimate and keep the learned distance`() {
        val tracker = tracker()
        assertEquals(Refill.Start, tracker.refill(null, true, TankFuel.GASOLINE))
        val before = tracker.drive(300)
        assertEquals(FuelBasis.ESTIMATED, before.basis)
        val estimated = tracker.adjustment.sinceFull!!.estimatedL
        assertEquals(21.4, estimated, 0.05)

        val refill = tracker.refill(estimated * 1.1, true, TankFuel.GASOLINE) as Refill.Adjust
        assertEquals(1.1, refill.factor, 1e-9)
        val after = tracker.drive(1)
        assertEquals(FuelBasis.ADJUSTED, after.basis)
        assertEquals(before.litersPerHour!! * 1.1, after.litersPerHour!!, 1e-9)
        assertEquals(100.0, after.range.learnedDistanceKm, 0.01)
        assertEquals(before.range.averageKmPerLiter!! / 1.1, after.range.averageKmPerLiter!!, 1e-6)
    }

    @Test fun `the second adjustment compares the pump with the raw estimate, not with the adjusted one`() {
        val tracker = tracker()
        tracker.refill(null, true, TankFuel.GASOLINE)
        repeat(2) {
            tracker.drive(300)
            tracker.refill(tracker.adjustment.sinceFull!!.estimatedL * 1.2, true, TankFuel.GASOLINE)
        }
        assertEquals(1.2, tracker.adjustment.factor, 1e-9)
    }

    @Test fun `a partial refill between full tanks is part of the sum`() {
        val tracker = tracker()
        tracker.refill(null, true, TankFuel.GASOLINE)
        tracker.drive(300)
        assertEquals(Refill.Partial(10.0), tracker.refill(10.0, false, TankFuel.GASOLINE))
        tracker.drive(100)
        val estimated = tracker.adjustment.sinceFull!!.estimatedL
        assertEquals(1.0, (tracker.refill(estimated - 10.0, true, TankFuel.GASOLINE) as Refill.Adjust).factor, 1e-9)
    }

    @Test fun `refused refills change nothing`() {
        val tracker = tracker()
        tracker.refill(null, true, TankFuel.GASOLINE)
        tracker.drive(20)
        assertRefused(tracker, Refill.TooShort, 20.0)
        tracker.drive(280)
        listOf(null, Double.NaN, 0.0, -3.0).forEach { assertRefused(tracker, Refill.InvalidLiters, it) }
        assertRefused(tracker, Refill.OverTank, 415.0)
        assertRefused(tracker, Refill.OutOfRange, 12.0)
        assertRefused(tracker, Refill.OutOfRange, 50.0)
    }

    private fun assertRefused(tracker: FuelTracker, expected: Refill, liters: Double?) {
        val before = tracker.adjustment
        assertEquals(expected, tracker.refill(liters, true, TankFuel.ETHANOL))
        assertEquals(before, tracker.adjustment)
    }

    @Test fun `undo restores factor, fuel, count and average with the driving done since`() {
        val tracker = tracker()
        tracker.refill(null, true, TankFuel.GASOLINE)
        tracker.drive(300)
        val before = tracker.adjustment.sinceFull!!
        val average = tracker.currentRange().averageKmPerLiter!!
        tracker.refill(30.0, true, TankFuel.ETHANOL)
        tracker.undoRefill()
        assertEquals(1.0, tracker.adjustment.factor, 0.0)
        assertEquals(TankFuel.GASOLINE, tracker.adjustment.tank)
        assertEquals(before, tracker.adjustment.sinceFull)
        assertEquals(average, tracker.currentRange().averageKmPerLiter!!, 1e-9)
        assertNull(tracker.adjustment.previous)

        tracker.refill(30.0, true, TankFuel.GASOLINE)
        tracker.drive(10)
        tracker.undoRefill()
        assertEquals(310.0, tracker.adjustment.sinceFull!!.distanceKm, 0.05)
        assertEquals(before.estimatedL * 310 / 300, tracker.adjustment.sinceFull!!.estimatedL, 0.01)
    }

    @Test fun `changing what is in the tank corrects the average at once`() {
        val tracker = tracker()
        val gasoline = tracker.drive(100).range.averageKmPerLiter!!
        val expected = tracker.averageAfter(tracker.adjustment.copy(tank = TankFuel.ETHANOL))!!
        tracker.setTank(TankFuel.ETHANOL)
        assertEquals(100.0, tracker.currentRange().learnedDistanceKm, 0.01)
        assertEquals(expected, tracker.currentRange().averageKmPerLiter!!, 1e-9)
        assertTrue(expected < gasoline * 0.7)
        assertEquals("matches what the car then shows", expected, tracker.drive(100).range.averageKmPerLiter!!, 0.01)
    }

    @Test fun `a measured consumption is neither adjusted nor counted`() {
        saved = FuelAdjustment(factor = 1.3, sinceFull = TankUsage())
        val reading = tracker().run { drive(60, Signal.FUEL_RATE to 8.0).also { flush() } }
        assertEquals(8.0, reading.litersPerHour!!, 0.0)
        assertEquals(FuelBasis.MEASURED, reading.basis)
        assertEquals(0.0, saved.sinceFull!!.distanceKm, 0.0)
    }

    @Test fun `the count survives closing the app and nothing is counted before a full tank`() {
        val first = tracker()
        first.drive(60)
        assertNull(first.adjustment.sinceFull)
        first.refill(null, true, TankFuel.HALF)
        first.drive(60)
        first.flush()
        val second = tracker()
        assertEquals(TankFuel.HALF, second.adjustment.tank)
        assertEquals(60.0, second.adjustment.sinceFull!!.distanceKm, 0.01)
        assertFalse(second.adjustment.adjusted)
        second.markFull(TankFuel.HALF)
        assertEquals(TankUsage(), second.adjustment.sinceFull)
    }
}
