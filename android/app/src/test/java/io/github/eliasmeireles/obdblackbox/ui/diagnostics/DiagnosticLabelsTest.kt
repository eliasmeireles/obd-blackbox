package io.github.eliasmeireles.obdblackbox.ui.diagnostics

import io.github.eliasmeireles.obdblackbox.ResourceTest
import io.github.eliasmeireles.obdblackbox.TestStrings
import io.github.eliasmeireles.obdblackbox.domain.Signal
import io.github.eliasmeireles.obdblackbox.domain.SignalCodes
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DiagnosticLabelsTest : ResourceTest() {
    @Test fun `codes read as words in both languages`() {
        assertEquals("Malha fechada", DiagnosticLabels.reading("fuel_system", 2.0, 2))
        assertEquals("99", DiagnosticLabels.reading("fuel_type", 99.0, 2))
        assertEquals("92,00", DiagnosticLabels.reading("baro_kpa", 92.0, 2))
        assertEquals("—", DiagnosticLabels.reading("fuel_system", null, 0))
        TestStrings.install("en")
        assertEquals("Closed loop", DiagnosticLabels.reading("fuel_system", 2.0, 2))
    }

    @Test fun `every code has a label`() {
        (SignalCodes.FUEL_SYSTEM.values + SignalCodes.FUEL_TYPE.values).forEach { code ->
            assertTrue(code, DiagnosticLabels.name(code) != code.replace('_', ' ').replaceFirstChar { it.uppercase() } || code in setOf("diesel"))
        }
    }

    @Test fun `a signal is not reported only when the ecu listed its pids without it`() {
        assertTrue(DiagnosticLabels.notReported(Signal.ODOMETER, listOf(0x0C, 0x0D)))
        assertFalse(DiagnosticLabels.notReported(Signal.RPM, listOf(0x0C, 0x0D)))
        assertFalse(DiagnosticLabels.notReported(Signal.ODOMETER, emptyList()))
    }
}
