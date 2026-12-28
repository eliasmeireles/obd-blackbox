package io.github.eliasmeireles.obdblackbox.domain.fuel

import io.github.eliasmeireles.obdblackbox.domain.Signal
import io.github.eliasmeireles.obdblackbox.domain.snapshot
import io.github.eliasmeireles.obdblackbox.domain.with
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class FuelEstimatorTest : io.github.eliasmeireles.obdblackbox.ResourceTest() {
    private val estimator = FuelEstimator()

    @Test fun `warm idle consumption is plausible`() {
        val lph = estimator.litersPerHour(snapshot(Signal.RPM to 800.0, Signal.MAP to 32.0, Signal.INTAKE_TEMP to 40.0))!!
        assertTrue("idle $lph L/h", lph in 0.5..2.0)
    }

    @Test fun `cruise gives realistic km per liter`() {
        val lph = estimator.litersPerHour(snapshot(Signal.RPM to 2200.0, Signal.MAP to 65.0, Signal.INTAKE_TEMP to 35.0))
        val kmpl = estimator.kmPerLiter(100.0, lph)!!
        assertTrue("cruise $kmpl km/l", kmpl in 7.0..20.0)
    }

    @Test fun `ethanol burns more volume than gasoline`() {
        val s = snapshot(Signal.RPM to 2000.0, Signal.MAP to 50.0)
        val ethanol = FuelEstimator(fuel = FuelType.ETHANOL).litersPerHour(s)!!
        assertTrue(ethanol > estimator.litersPerHour(s)!!)
    }

    @Test fun `stopped engine burns nothing and missing data gives null`() {
        assertEquals(0.0, estimator.litersPerHour(snapshot(Signal.RPM to 0.0, Signal.MAP to 98.0))!!, 0.0)
        assertNull(estimator.litersPerHour(snapshot(Signal.RPM to 800.0)))
        assertNull(estimator.kmPerLiter(0.0, 1.0))
    }

    private val cruise = snapshot(Signal.RPM to 2200.0, Signal.MAP to 65.0, Signal.INTAKE_TEMP to 35.0, Signal.SPEED to 100.0)

    @Test fun `each tank content has its own consumption`() {
        val flex = FuelEstimator(EngineSpec(1.8), FuelType.FLEX)
        // 65 kPa, 1.8 L, 2200 rpm at 35 C take 69.86 kg of air an hour; Brazilian gasoline burns 9.80 kg a litre, pump ethanol 6.79.
        assertEquals(7.13, flex.litersPerHour(cruise, TankFuel.GASOLINE)!!, 0.01)
        assertEquals(8.43, flex.litersPerHour(cruise, TankFuel.HALF)!!, 0.01)
        assertEquals(10.29, flex.litersPerHour(cruise, TankFuel.ETHANOL)!!, 0.01)
    }

    @Test fun `ethanol told by the car wins over the choice`() {
        val flex = FuelEstimator(EngineSpec(1.8), FuelType.FLEX)
        val told = cruise.with(Signal.ETHANOL to 100.0)
        assertEquals(10.29, flex.litersPerHour(told, TankFuel.GASOLINE)!!, 0.01)
        assertEquals(6.38, flex.litersPerHour(cruise.with(Signal.ETHANOL to 0.0), TankFuel.ETHANOL)!!, 0.01)
        val diesel = FuelEstimator(fuel = FuelType.DIESEL)
        assertEquals(diesel.litersPerHour(cruise)!!, diesel.litersPerHour(told)!!, 0.0)
    }

    @Test fun `the car's own consumption comes first, then its air flow`() {
        val flow = cruise.with(Signal.AIR_FLOW to 10.0)
        assertEquals(36.0 / FuelType.GASOLINE.airKgPerLiter(), estimator.litersPerHour(flow)!!, 0.0001)
        assertEquals("a car that only answers 0 is not trusted", false, estimator.rate(flow.with(Signal.FUEL_RATE to 0.0))!!.measured)
        assertEquals(FuelRate(6.5, true), estimator.rate(flow.with(Signal.FUEL_RATE to 6.5)))
        assertEquals("after a real value, 0 is a cut", FuelRate(0.0, true), estimator.rate(flow.with(Signal.FUEL_RATE to 0.0)))
    }

    @Test fun `only an unloaded moving engine counts as fuel cut`() {
        val coasting = cruise.with(Signal.FUEL_SYSTEM to 4.0, Signal.MAP to 25.0)
        assertEquals(0.0, estimator.litersPerHour(coasting)!!, 0.0)
        assertTrue("high load has the same code", estimator.litersPerHour(coasting.with(Signal.MAP to 95.0))!! > 5)
        assertTrue("stopped", estimator.litersPerHour(coasting.with(Signal.SPEED to 0.0))!! > 0)
        assertTrue("closed loop", estimator.litersPerHour(coasting.with(Signal.FUEL_SYSTEM to 2.0))!! > 0)
        val noMap = snapshot(Signal.RPM to 2000.0, Signal.SPEED to 60.0, Signal.FUEL_SYSTEM to 4.0, Signal.AIR_FLOW to 5.0)
        assertEquals(0.0, estimator.litersPerHour(noMap.with(Signal.ENGINE_LOAD to 12.0))!!, 0.0)
        assertTrue(estimator.litersPerHour(noMap.with(Signal.ENGINE_LOAD to 90.0))!! > 0)
        assertTrue("no load information: not a cut", estimator.litersPerHour(noMap)!! > 0)
    }
}
