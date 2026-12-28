package io.github.eliasmeireles.obdblackbox.domain.obd

import io.github.eliasmeireles.obdblackbox.domain.Signal

/** Standard OBD-II mode 01 PIDs (SAE J1979) read by the monitor. */
enum class Pid(
    val code: Int,
    val signal: Signal,
    val dataBytes: Int,
    private val formula: (IntArray) -> Double,
) {
    ENGINE_LOAD(0x04, Signal.ENGINE_LOAD, 1, { percent(it[0]) }),
    COOLANT_TEMP(0x05, Signal.COOLANT_TEMP, 1, { celsius(it[0]) }),
    SHORT_FUEL_TRIM(0x06, Signal.SHORT_FUEL_TRIM, 1, { fuelTrim(it[0]) }),
    LONG_FUEL_TRIM(0x07, Signal.LONG_FUEL_TRIM, 1, { fuelTrim(it[0]) }),
    MAP(0x0B, Signal.MAP, 1, { it[0].toDouble() }),
    RPM(0x0C, Signal.RPM, 2, { word(it) / 4.0 }),
    SPEED(0x0D, Signal.SPEED, 1, { it[0].toDouble() }),
    TIMING_ADVANCE(0x0E, Signal.TIMING_ADVANCE, 1, { it[0] / 2.0 - 64.0 }),
    INTAKE_TEMP(0x0F, Signal.INTAKE_TEMP, 1, { celsius(it[0]) }),
    THROTTLE(0x11, Signal.THROTTLE, 1, { percent(it[0]) }),
    O2_B1S1(0x14, Signal.O2_B1S1, 2, { it[0] / 200.0 }),
    O2_B1S2(0x15, Signal.O2_B1S2, 2, { it[0] / 200.0 }),
    FUEL_LEVEL(0x2F, Signal.FUEL_LEVEL, 1, { percent(it[0]) }),
    MODULE_VOLTAGE(0x42, Signal.MODULE_VOLTAGE, 2, { word(it) / 1000.0 }),
    PEDAL(0x49, Signal.PEDAL, 1, { percent(it[0]) }),
    COMMANDED_THROTTLE(0x4C, Signal.COMMANDED_THROTTLE, 1, { percent(it[0]) }),
    /** The first byte is bank 1, the second one bank 2. */
    FUEL_SYSTEM(0x03, Signal.FUEL_SYSTEM, 2, { it[0].toDouble() }),
    RUN_TIME(0x1F, Signal.RUN_TIME, 2, { word(it) }),
    BAROMETRIC(0x33, Signal.BAROMETRIC, 1, { it[0].toDouble() }),
    RELATIVE_THROTTLE(0x45, Signal.RELATIVE_THROTTLE, 1, { percent(it[0]) }),
    THROTTLE_B(0x47, Signal.THROTTLE_B, 1, { percent(it[0]) }),
    PEDAL_E(0x4A, Signal.PEDAL_E, 1, { percent(it[0]) }),
    AIR_FLOW(0x10, Signal.AIR_FLOW, 2, { word(it) / 100.0 }),
    ABSOLUTE_LOAD(0x43, Signal.ABSOLUTE_LOAD, 2, { word(it) * 100.0 / 255.0 }),
    COMMANDED_LAMBDA(0x44, Signal.COMMANDED_LAMBDA, 2, { word(it) / 32768.0 }),
    AMBIENT_TEMP(0x46, Signal.AMBIENT_TEMP, 1, { celsius(it[0]) }),
    FUEL_TYPE(0x51, Signal.FUEL_TYPE, 1, { it[0].toDouble() }),
    ETHANOL(0x52, Signal.ETHANOL, 1, { percent(it[0]) }),
    OIL_TEMP(0x5C, Signal.OIL_TEMP, 1, { celsius(it[0]) }),
    FUEL_RATE(0x5E, Signal.FUEL_RATE, 2, { word(it) / 20.0 }),
    ODOMETER(0xA6, Signal.ODOMETER, 4, { it.take(4).fold(0L) { total, byte -> total shl 8 or byte.toLong() } / 10.0 });

    fun decode(data: IntArray): Double {
        require(data.size >= dataBytes) { "PID %02X needs $dataBytes bytes, got ${data.size}".format(code) }
        return formula(data)
    }

    companion object {
        private val byCode = entries.associateBy { it.code }

        fun fromCode(code: Int): Pid? = byCode[code]
    }
}

private fun percent(a: Int) = a * 100.0 / 255.0

private fun celsius(a: Int) = a - 40.0

private fun fuelTrim(a: Int) = (a - 128) * 100.0 / 128.0

private fun word(data: IntArray) = (data[0] shl 8 or data[1]).toDouble()
