package io.github.eliasmeireles.obdblackbox.domain.fuel

import io.github.eliasmeireles.obdblackbox.domain.Signal
import io.github.eliasmeireles.obdblackbox.domain.SignalCodes
import io.github.eliasmeireles.obdblackbox.domain.VehicleSnapshot

/** Volumetric efficiency is an average guess, corrected by the refill adjustment ([FuelAdjustment.factor]). */
data class EngineSpec(val displacementL: Double = 1.6, val volumetricEfficiency: Double = 0.80)

/** Consumption before the refill adjustment; [measured] when the car itself told it. */
data class FuelRate(val litersPerHour: Double, val measured: Boolean)

/**
 * Best consumption the car allows: its own measure, then the air flow it measures, then a speed-density estimate
 * (MAP, rpm and intake temperature). The estimates are approximate until adjusted against a real tank.
 */
class FuelEstimator(
    private val engine: EngineSpec = EngineSpec(),
    private val fuel: FuelType = FuelType.GASOLINE,
) {
    /** Some ECUs list the consumption PID and always answer 0: it counts only after a first positive value. */
    private var measures = false

    fun rate(s: VehicleSnapshot, tank: TankFuel = TankFuel.GASOLINE): FuelRate? {
        val measured = s[Signal.FUEL_RATE]
        if (measured != null && measured > 0.0) measures = true
        if (measures && measured != null) return FuelRate(measured, measured = true)
        return litersPerHour(s, tank)?.let { FuelRate(it, measured = false) }
    }

    fun airKgPerLiter(tank: TankFuel): Double = fuel.airKgPerLiter(tank)

    /** The estimate, from the air entering the engine. */
    fun litersPerHour(s: VehicleSnapshot, tank: TankFuel = TankFuel.GASOLINE): Double? {
        if (s[Signal.RPM]?.let { it <= 0.0 } == true || fuelCut(s)) return 0.0
        val airKgPerS = s[Signal.AIR_FLOW]?.takeIf { it > 0.0 }?.let { it / G_PER_KG } ?: speedDensityAir(s) ?: return null
        val trim = 1.0 + ((s[Signal.SHORT_FUEL_TRIM] ?: 0.0) + (s[Signal.LONG_FUEL_TRIM] ?: 0.0)) / 100.0
        return airKgPerS * trim * SECONDS_PER_HOUR / fuel.airKgPerLiter(tank, s[Signal.ETHANOL])
    }

    fun kmPerLiter(speedKmh: Double?, litersPerHour: Double?): Double? {
        if (speedKmh == null || litersPerHour == null || speedKmh < MIN_SPEED_KMH || litersPerHour <= 0.0) return null
        return speedKmh / litersPerHour
    }

    private fun speedDensityAir(s: VehicleSnapshot): Double? {
        val rpm = s[Signal.RPM] ?: return null
        val mapKpa = s[Signal.MAP] ?: return null
        val intakeK = (s[Signal.INTAKE_TEMP] ?: DEFAULT_INTAKE_C) + KELVIN
        return mapKpa * PA_PER_KPA * (engine.displacementL / L_PER_M3) * (rpm / RPM_PER_CYCLE) *
            engine.volumetricEfficiency / (AIR_GAS_CONSTANT * intakeK)
    }

    /** The mixture code is the same for fuel cut and for high load; only a moving car with an unloaded engine is a cut. */
    private fun fuelCut(s: VehicleSnapshot): Boolean {
        if (s[Signal.FUEL_SYSTEM]?.toInt() != SignalCodes.LOAD_OR_FUEL_CUT || (s[Signal.SPEED] ?: 0.0) <= 0.0) return false
        return s[Signal.MAP]?.let { it < CUT_MAX_MAP_KPA } ?: s[Signal.ENGINE_LOAD]?.let { it < CUT_MAX_LOAD_PERCENT } ?: false
    }

    private companion object {
        const val DEFAULT_INTAKE_C = 30.0
        const val KELVIN = 273.15
        const val PA_PER_KPA = 1_000.0
        const val L_PER_M3 = 1_000.0
        const val G_PER_KG = 1_000.0
        const val RPM_PER_CYCLE = 120.0
        const val AIR_GAS_CONSTANT = 287.05
        const val SECONDS_PER_HOUR = 3_600.0
        const val MIN_SPEED_KMH = 3.0
        const val CUT_MAX_MAP_KPA = 50.0
        const val CUT_MAX_LOAD_PERCENT = 30.0
    }
}
