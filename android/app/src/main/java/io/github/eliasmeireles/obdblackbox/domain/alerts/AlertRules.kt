package io.github.eliasmeireles.obdblackbox.domain.alerts

import io.github.eliasmeireles.obdblackbox.i18n.text
import io.github.eliasmeireles.obdblackbox.R
import io.github.eliasmeireles.obdblackbox.domain.Signal
import io.github.eliasmeireles.obdblackbox.domain.VehicleSnapshot
import io.github.eliasmeireles.obdblackbox.domain.format.formatPt

/** Keeps state between samples (pedal rest position, how long a limit is exceeded), so use one instance per session. */
class AlertRules(private val limits: AlertThresholds = AlertThresholds()) {
    // shortcut: one wrong low reading lowers the rest for the whole session, filter it if real recordings show any
    private val releasedPct = mutableMapOf<Signal, Double>()
    private val lowVoltage = SustainedCondition(limits.holdMs, limits.maxGapMs)
    private val leanMixture = SustainedCondition(limits.holdMs, limits.maxGapMs)
    private val richMixture = SustainedCondition(limits.holdMs, limits.maxGapMs)

    fun evaluate(snapshot: VehicleSnapshot): List<Alert> {
        learnReleasedPosition(snapshot)
        return listOfNotNull(
            lowVoltage(snapshot),
            overheat(snapshot),
            idleDrop(snapshot),
            noThrottleResponse(snapshot),
            mixture(snapshot),
        ).sortedBy { it.severity != Severity.CRITICAL }
    }

    private fun learnReleasedPosition(s: VehicleSnapshot) {
        if (!s.isEngineRunning()) return
        for (signal in listOf(Signal.PEDAL, Signal.THROTTLE)) {
            val value = s[signal] ?: continue
            releasedPct[signal] = minOf(value, releasedPct[signal] ?: value)
        }
    }

    private fun lowVoltage(s: VehicleSnapshot): Alert? {
        val volts = s[Signal.MODULE_VOLTAGE].takeIf { s.isEngineRunning() }
        val low = lowVoltage.update(
            s.timestampMs,
            exceeded = volts != null && volts < limits.minRunningVoltage,
            recovered = volts == null || volts >= limits.recoveredVoltage,
        )
        if (volts == null || !low) return null
        return Alert(AlertId.LOW_VOLTAGE, Severity.WARNING, text(R.string.msg_tensao_baixa_com_motor_ligado_value_v, (volts.formatPt(1)).toString()))
    }

    private fun overheat(s: VehicleSnapshot): Alert? {
        val coolant = s[Signal.COOLANT_TEMP] ?: return null
        if (coolant <= limits.maxCoolantC) return null
        return Alert(AlertId.OVERHEAT, Severity.CRITICAL, text(R.string.msg_motor_quente_value_c, (coolant.formatPt(0)).toString()))
    }

    private fun idleDrop(s: VehicleSnapshot): Alert? {
        val rpm = s[Signal.RPM] ?: return null
        if (!s.isEngineRunning() || rpm >= limits.minIdleRpm || isStopped(s).not() || isPedalPressed(s)) return null
        return Alert(AlertId.IDLE_DROP, Severity.CRITICAL, text(R.string.msg_marcha_lenta_caindo_value_rpm, (rpm.formatPt(0)).toString()))
    }

    private fun noThrottleResponse(s: VehicleSnapshot): Alert? {
        val rpm = s[Signal.RPM] ?: return null
        val pedal = s[pedalSignal(s)] ?: return null
        if (!s.isEngineRunning() || rpm >= limits.minIdleRpm || !isPedalPressed(s)) return null
        return Alert(
            AlertId.NO_THROTTLE_RESPONSE,
            Severity.CRITICAL,
            text(R.string.msg_acelerador_sem_resposta_pedal_value_value_rpm, (pedal.formatPt(0)).toString(), (rpm.formatPt(0)).toString()),
        )
    }

    private fun mixture(s: VehicleSnapshot): Alert? {
        val trim = totalFuelTrim(s)
        val lean = leanMixture.exceeds(s.timestampMs, trim)
        val rich = richMixture.exceeds(s.timestampMs, trim?.unaryMinus())
        return when {
            trim == null -> null
            lean ->
                Alert(AlertId.LEAN_MIXTURE, Severity.WARNING, text(R.string.msg_mistura_pobre_correcao_value, (trim.formatPt(0)).toString()))
            rich ->
                Alert(AlertId.RICH_MIXTURE, Severity.WARNING, text(R.string.msg_mistura_rica_correcao_value, (trim.formatPt(0)).toString()))
            else -> null
        }
    }

    private fun SustainedCondition.exceeds(at: Long, trim: Double?) = update(
        at,
        exceeded = trim != null && trim > limits.maxFuelTrimPct,
        recovered = trim == null || trim < limits.recoveredFuelTrimPct,
    )

    /** Null while the trim says nothing about the mixture: engine off or still cold, or no trim reading. */
    private fun totalFuelTrim(s: VehicleSnapshot): Double? {
        val coolant = s[Signal.COOLANT_TEMP]
        if (!s.isEngineRunning() || (coolant != null && coolant < limits.warmCoolantC)) return null
        val trims = listOfNotNull(s[Signal.SHORT_FUEL_TRIM], s[Signal.LONG_FUEL_TRIM])
        return if (trims.isEmpty()) null else trims.sum()
    }

    private fun isStopped(s: VehicleSnapshot) = (s[Signal.SPEED] ?: 0.0) < limits.stoppedSpeedKmh

    private fun isPedalPressed(s: VehicleSnapshot): Boolean {
        val signal = pedalSignal(s)
        val value = s[signal] ?: return false
        return value - (releasedPct[signal] ?: value) >= limits.pressedPedalPct
    }

    private fun pedalSignal(s: VehicleSnapshot) = if (s[Signal.PEDAL] != null) Signal.PEDAL else Signal.THROTTLE
}
