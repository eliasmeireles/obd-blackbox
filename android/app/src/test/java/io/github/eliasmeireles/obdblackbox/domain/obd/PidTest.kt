package io.github.eliasmeireles.obdblackbox.domain.obd

import org.junit.Assert.assertEquals
import org.junit.Test

class PidTest : io.github.eliasmeireles.obdblackbox.ResourceTest() {
    @Test fun `rpm uses two bytes divided by four`() = assertEquals(1726.0, Pid.RPM.decode(intArrayOf(0x1A, 0xF8)), 0.001)

    @Test fun `coolant is offset by 40`() = assertEquals(83.0, Pid.COOLANT_TEMP.decode(intArrayOf(0x7B)), 0.001)

    @Test fun `fuel trim is centered on 128`() {
        assertEquals(0.0, Pid.SHORT_FUEL_TRIM.decode(intArrayOf(0x80)), 0.001)
        assertEquals(25.0, Pid.SHORT_FUEL_TRIM.decode(intArrayOf(0xA0)), 0.001)
        assertEquals(-100.0, Pid.LONG_FUEL_TRIM.decode(intArrayOf(0x00)), 0.001)
    }

    @Test fun `module voltage is millivolts`() = assertEquals(14.0, Pid.MODULE_VOLTAGE.decode(intArrayOf(0x36, 0xB0)), 0.001)

    @Test fun `o2 voltage uses first byte`() = assertEquals(0.45, Pid.O2_B1S1.decode(intArrayOf(0x5A, 0xFF)), 0.001)

    @Test fun `rear o2 voltage uses first byte and ignores trim byte`() {
        assertEquals(Pid.O2_B1S2, Pid.fromCode(0x15))
        assertEquals(0.80, Pid.O2_B1S2.decode(intArrayOf(0xA0, 0x00)), 0.001)
        assertEquals(0.80, Pid.O2_B1S2.decode(intArrayOf(0xA0, 0xFF)), 0.001)
    }

    @Test(expected = IllegalArgumentException::class)
    fun `rear o2 needs two bytes`() { Pid.O2_B1S2.decode(intArrayOf(0xA0)) }

    @Test fun `percent pids scale to 100`() = assertEquals(100.0, Pid.THROTTLE.decode(intArrayOf(0xFF)), 0.001)

    @Test fun `timing advance is offset`() = assertEquals(10.0, Pid.TIMING_ADVANCE.decode(intArrayOf(148)), 0.001)

    @Test(expected = IllegalArgumentException::class)
    fun `decode rejects short data`() {
        Pid.RPM.decode(intArrayOf(0x1A))
    }

    private fun decoded(pid: Pid, vararg data: Int) = pid.decode(data)

    @Test fun `codes keep the byte of bank 1`() {
        assertEquals(2.0, decoded(Pid.FUEL_SYSTEM, 0x02, 0x04), 0.0)
        assertEquals(3.0, decoded(Pid.FUEL_TYPE, 0x03), 0.0)
    }

    @Test fun `one byte formulas of the slow signals`() {
        assertEquals(92.0, decoded(Pid.BAROMETRIC, 0x5C), 0.001)
        assertEquals(20.0, decoded(Pid.RELATIVE_THROTTLE, 0x33), 0.001)
        assertEquals(20.0, decoded(Pid.THROTTLE_B, 0x33), 0.001)
        assertEquals(20.0, decoded(Pid.PEDAL_E, 0x33), 0.001)
        assertEquals(-5.0, decoded(Pid.AMBIENT_TEMP, 0x23), 0.001)
        assertEquals(100.0, decoded(Pid.ETHANOL, 0xFF), 0.001)
        assertEquals(95.0, decoded(Pid.OIL_TEMP, 0x87), 0.001)
    }

    @Test fun `multi byte formulas of the slow signals`() {
        assertEquals(512.0, decoded(Pid.RUN_TIME, 0x02, 0x00), 0.001)
        assertEquals(12.34, decoded(Pid.AIR_FLOW, 0x04, 0xD2), 0.001)
        assertEquals(200.0, decoded(Pid.ABSOLUTE_LOAD, 0x01, 0xFE), 0.001)
        assertEquals(1.0, decoded(Pid.COMMANDED_LAMBDA, 0x80, 0x00), 0.001)
        assertEquals(12.8, decoded(Pid.FUEL_RATE, 0x01, 0x00), 0.001)
        assertEquals(123456.7, decoded(Pid.ODOMETER, 0x00, 0x12, 0xD6, 0x87), 0.001)
        assertEquals(429496729.5, decoded(Pid.ODOMETER, 0xFF, 0xFF, 0xFF, 0xFF), 0.001)
    }

    @Test fun `every signal has one pid and the bridge accepts the whole list`() {
        assertEquals(io.github.eliasmeireles.obdblackbox.domain.Signal.entries.toSet(), Pid.entries.map { it.signal }.toSet())
        assertEquals(Pid.entries.size, Pid.entries.map { it.code }.toSet().size)
        assertEquals(true, Pid.entries.size <= 32)
    }
}
