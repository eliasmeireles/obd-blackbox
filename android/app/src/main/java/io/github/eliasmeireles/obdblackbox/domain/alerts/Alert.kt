package io.github.eliasmeireles.obdblackbox.domain.alerts

enum class Severity { WARNING, CRITICAL }

enum class AlertId { LOW_VOLTAGE, OVERHEAT, IDLE_DROP, NO_THROTTLE_RESPONSE, LEAN_MIXTURE, RICH_MIXTURE }

data class Alert(val id: AlertId, val severity: Severity, val message: String)

data class AlertThresholds(
    val minRunningVoltage: Double = 13.0,
    val recoveredVoltage: Double = 13.2,
    val maxCoolantC: Double = 105.0,
    val minIdleRpm: Double = 600.0,
    /** Short plus long term trim. */
    val maxFuelTrimPct: Double = 20.0,
    val recoveredFuelTrimPct: Double = 17.0,
    val warmCoolantC: Double = 70.0,
    /** Points above the released position, which is not 0% on every car. */
    val pressedPedalPct: Double = 15.0,
    val stoppedSpeedKmh: Double = 3.0,
    /** Voltage and mixture peaks on a real car last less than 3 s. */
    val holdMs: Long = 4_000L,
    /** Without readings for longer than this, the hold starts over. */
    val maxGapMs: Long = 5_000L,
)
