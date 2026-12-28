package io.github.eliasmeireles.obdblackbox.domain.alerts

import io.github.eliasmeireles.obdblackbox.domain.Signal
import io.github.eliasmeireles.obdblackbox.domain.idle
import io.github.eliasmeireles.obdblackbox.domain.with
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AlertRulesTest : io.github.eliasmeireles.obdblackbox.ResourceTest() {
    private val rules = AlertRules()

    private fun ids(vararg changes: Pair<Signal, Double>) = rules.evaluate(idle().with(*changes)).map { it.id }

    private var now = 0L

    /** Alerts of the last sample after [seconds] with these values, five samples per second. */
    private fun after(seconds: Double, vararg changes: Pair<Signal, Double>, without: Set<Signal> = emptySet()): List<AlertId> {
        var last = emptyList<AlertId>()
        repeat((seconds * 5).toInt()) {
            now += 200
            val sample = idle(now).with(*changes)
            last = rules.evaluate(sample.copy(values = sample.values - without)).map { it.id }
        }
        return last
    }

    @Test fun `healthy idle has no alerts`() = assertTrue(rules.evaluate(idle()).isEmpty())

    @Test fun `low voltage must last and only matters with engine running`() {
        assertTrue(after(4.0, Signal.MODULE_VOLTAGE to 12.4).isEmpty())
        assertEquals(listOf(AlertId.LOW_VOLTAGE), after(0.2, Signal.MODULE_VOLTAGE to 12.4))
        assertTrue(after(10.0, Signal.MODULE_VOLTAGE to 12.4, Signal.RPM to 0.0).isEmpty())
        assertTrue(after(2.0, Signal.MODULE_VOLTAGE to 12.4).isEmpty())
    }

    @Test fun `low voltage stays until it recovers past the margin`() {
        after(5.0, Signal.MODULE_VOLTAGE to 12.9)
        assertEquals(listOf(AlertId.LOW_VOLTAGE), after(1.0, Signal.MODULE_VOLTAGE to 13.1))
        assertTrue(after(0.2, Signal.MODULE_VOLTAGE to 13.2).isEmpty())
    }

    @Test fun `two second peaks never alert, even repeated`() {
        repeat(5) {
            assertTrue(after(2.0, Signal.MODULE_VOLTAGE to 12.0, Signal.SHORT_FUEL_TRIM to -30.0).isEmpty())
            assertTrue(after(1.0).isEmpty())
        }
    }

    @Test fun `a peak that settles inside the margin does not alert`() {
        after(1.0, Signal.MODULE_VOLTAGE to 12.9, Signal.SHORT_FUEL_TRIM to 21.0)
        assertTrue(after(10.0, Signal.MODULE_VOLTAGE to 13.1, Signal.SHORT_FUEL_TRIM to 18.0).isEmpty())
    }

    @Test fun `idle drop when stopped and pedal released`() {
        assertEquals(listOf(AlertId.IDLE_DROP), ids(Signal.RPM to 520.0))
        assertTrue(ids(Signal.RPM to 520.0, Signal.SPEED to 40.0).isEmpty())
    }

    @Test fun `pedal pressed with low rpm means no throttle response`() {
        rules.evaluate(idle())
        assertEquals(listOf(AlertId.NO_THROTTLE_RESPONSE), ids(Signal.RPM to 480.0, Signal.PEDAL to 35.0))
    }

    @Test fun `throttle is used when pedal pid is missing`() {
        fun throttleOnly(throttle: Double) = rules.evaluate(
            idle().copy(values = idle().values - Signal.PEDAL + (Signal.THROTTLE to throttle) + (Signal.RPM to 450.0)),
        ).map { it.id }
        rules.evaluate(idle())
        assertEquals(listOf(AlertId.IDLE_DROP), throttleOnly(17.0))
        assertEquals(listOf(AlertId.NO_THROTTLE_RESPONSE), throttleOnly(35.0))
    }

    @Test fun `pedal that rests above zero is released until it is really pressed`() {
        assertTrue(ids(Signal.PEDAL to 19.2).isEmpty())
        assertEquals(listOf(AlertId.IDLE_DROP), ids(Signal.RPM to 560.0, Signal.PEDAL to 19.6))
        assertEquals(listOf(AlertId.NO_THROTTLE_RESPONSE), ids(Signal.RPM to 480.0, Signal.PEDAL to 45.0))
        assertEquals(listOf(AlertId.IDLE_DROP), ids(Signal.RPM to 480.0, Signal.PEDAL to 19.2))
    }

    @Test fun `pedal position is not learned with the engine off`() {
        ids(Signal.RPM to 0.0, Signal.PEDAL to 0.0)
        assertEquals(listOf(AlertId.IDLE_DROP), ids(Signal.RPM to 560.0, Signal.PEDAL to 19.6))
    }

    @Test fun `short plus long trim beyond the limit flags mixture`() {
        assertEquals(listOf(AlertId.LEAN_MIXTURE), after(5.0, Signal.SHORT_FUEL_TRIM to 8.0, Signal.LONG_FUEL_TRIM to 14.0))
        assertEquals(listOf(AlertId.RICH_MIXTURE), after(5.0, Signal.SHORT_FUEL_TRIM to -5.0, Signal.LONG_FUEL_TRIM to -16.4))
        assertTrue(after(5.0, Signal.SHORT_FUEL_TRIM to 24.0, Signal.LONG_FUEL_TRIM to -16.4).isEmpty())
    }

    @Test fun `trim swinging around the limit still alerts and clears below the margin`() {
        repeat(6) {
            after(0.4, Signal.SHORT_FUEL_TRIM to -6.0, Signal.LONG_FUEL_TRIM to -16.0)
            after(0.4, Signal.SHORT_FUEL_TRIM to -2.0, Signal.LONG_FUEL_TRIM to -16.0)
        }
        assertEquals(listOf(AlertId.RICH_MIXTURE), after(0.2, Signal.SHORT_FUEL_TRIM to -2.0, Signal.LONG_FUEL_TRIM to -16.0))
        assertTrue(after(0.2, Signal.SHORT_FUEL_TRIM to 0.0, Signal.LONG_FUEL_TRIM to -16.0).isEmpty())
    }

    @Test fun `mixture waits for a warm engine, unless the car has no temperature`() {
        val trim = Signal.LONG_FUEL_TRIM to 25.0
        assertTrue(after(10.0, trim, Signal.COOLANT_TEMP to 69.0).isEmpty())
        assertTrue(after(2.0, trim, Signal.COOLANT_TEMP to 70.0).isEmpty())
        assertEquals(listOf(AlertId.LEAN_MIXTURE), after(3.0, trim, Signal.COOLANT_TEMP to 70.0))
        assertEquals(listOf(AlertId.LEAN_MIXTURE), after(5.0, trim, without = setOf(Signal.COOLANT_TEMP)))
    }

    @Test fun `one trim is enough and missing signals start the count over`() {
        val low = arrayOf(Signal.LONG_FUEL_TRIM to 25.0, Signal.MODULE_VOLTAGE to 12.4)
        val both = listOf(AlertId.LOW_VOLTAGE, AlertId.LEAN_MIXTURE)
        assertEquals(both, after(5.0, *low, without = setOf(Signal.SHORT_FUEL_TRIM)))
        assertTrue(after(0.2, *low, without = setOf(Signal.SHORT_FUEL_TRIM, Signal.LONG_FUEL_TRIM, Signal.MODULE_VOLTAGE)).isEmpty())
        assertTrue(after(3.0, *low).isEmpty())
        assertEquals(both, after(2.0, *low))
        assertEquals(listOf(AlertId.LEAN_MIXTURE), after(5.0, Signal.SHORT_FUEL_TRIM to 24.0))
    }

    @Test fun `a gap in the readings starts the count over`() {
        after(3.0, Signal.MODULE_VOLTAGE to 12.4)
        now += 6_000
        assertTrue(after(3.0, Signal.MODULE_VOLTAGE to 12.4).isEmpty())
        assertEquals(listOf(AlertId.LOW_VOLTAGE), after(2.0, Signal.MODULE_VOLTAGE to 12.4))
    }

    @Test fun `critical alerts come first and messages use comma decimals and the total trim`() {
        val changes = arrayOf(Signal.MODULE_VOLTAGE to 12.4, Signal.SHORT_FUEL_TRIM to 10.0, Signal.LONG_FUEL_TRIM to 15.0)
        after(5.0, *changes)
        val alerts = rules.evaluate(idle(now + 200).with(*changes, Signal.RPM to 500.0))
        assertEquals(listOf(AlertId.IDLE_DROP, AlertId.LOW_VOLTAGE, AlertId.LEAN_MIXTURE), alerts.map { it.id })
        assertTrue(alerts.any { it.message == "Tensão baixa com motor ligado: 12,4 V" })
        assertTrue(alerts.any { it.message == "Mistura pobre: correção total +25%" })
    }

    @Test fun `overheat is critical`() = assertEquals(listOf(AlertId.OVERHEAT), ids(Signal.COOLANT_TEMP to 108.0))
}
