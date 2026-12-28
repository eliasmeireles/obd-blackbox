package io.github.eliasmeireles.obdblackbox.domain.alerts

import org.junit.Assert.assertEquals
import org.junit.Test

class CriticalAlertGateTest {
    private val gate = CriticalAlertGate()
    private val hot = Alert(AlertId.OVERHEAT, Severity.CRITICAL, "hot")
    private val idle = Alert(AlertId.IDLE_DROP, Severity.CRITICAL, "idle")

    /** Seconds in which [alert] sounded, with one reading per second in [present]. */
    private fun sounds(present: Iterable<Int>, alert: Alert = hot, simulated: Boolean = false) =
        present.filter { gate.due(listOf(alert), simulated, it * 1_000L).isNotEmpty() }

    @Test fun `a lasting alert sounds once`() = assertEquals(listOf(0), sounds(0..600))

    @Test fun `an alert back within 10 seconds is the same occurrence`() =
        assertEquals(listOf(0), sounds((0..300 step 10).toList()))

    @Test fun `a new occurrence sounds again after the interval`() =
        assertEquals(listOf(0, 71), sounds(listOf(0, 1, 71, 72)))

    @Test fun `a new occurrence inside the interval waits for its end`() {
        assertEquals(listOf(0, 60), sounds((0..5) + (30..90)))
    }

    @Test fun `a new occurrence that ends inside the interval stays silent`() =
        assertEquals(listOf(0), sounds((0..5) + (30..40)))

    @Test fun `different kinds do not wait for each other`() {
        assertEquals(listOf(hot), gate.due(listOf(hot), false, 0))
        assertEquals(listOf(idle), gate.due(listOf(hot, idle), false, 1_000))
    }

    @Test fun `only critical alerts sound`() =
        assertEquals(emptyList<Int>(), sounds(0..100, Alert(AlertId.LOW_VOLTAGE, Severity.WARNING, "low")))

    @Test fun `a simulated alert does not silence a real one`() {
        assertEquals(listOf(0), sounds(0..5, simulated = true))
        assertEquals(listOf(6), sounds(6..10))
    }
}
