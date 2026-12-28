package io.github.eliasmeireles.obdblackbox.domain.fuel

import io.github.eliasmeireles.obdblackbox.R
import io.github.eliasmeireles.obdblackbox.domain.Signal
import io.github.eliasmeireles.obdblackbox.domain.VehicleSnapshot
import io.github.eliasmeireles.obdblackbox.i18n.text

/** Where the consumption shown comes from. */
enum class FuelBasis(private val labelId: Int) {
    ESTIMATED(R.string.msg_estimado),
    ADJUSTED(R.string.msg_ajustado),
    MEASURED(R.string.msg_medido);

    val label: String get() = text(labelId)
}

data class FuelReading(val litersPerHour: Double?, val kmPerLiter: Double?, val basis: FuelBasis, val range: FuelRange)

/** Consumption, range and the refill adjustment of one car. Refills come from the screen, readings from the session. */
class FuelTracker(
    private val estimator: FuelEstimator = FuelEstimator(),
    private val tankCapacityL: Double = DEFAULT_TANK_LITERS,
    historyStore: FuelHistoryStore = FuelHistoryStore.NONE,
    private val adjustmentStore: FuelAdjustmentStore = FuelAdjustmentStore.NONE,
) {
    private val rangeEstimator = FuelRangeEstimator(historyStore, tankCapacityL, ::onUsage)
    private var lastSaveMs: Long? = null
    private var dirty = false

    @get:Synchronized
    var adjustment: FuelAdjustment = adjustmentStore.load()
        private set

    @get:Synchronized
    var basis: FuelBasis = estimateBasis()
        private set

    @Synchronized
    fun advance(snapshot: VehicleSnapshot): FuelReading {
        val rate = estimator.rate(snapshot, adjustment.tank)
        if (rate != null) basis = if (rate.measured) FuelBasis.MEASURED else estimateBasis()
        val lph = rate?.let { if (it.measured) it.litersPerHour else it.litersPerHour * adjustment.factor }
        val range = rangeEstimator.advance(snapshot, lph)
        val lastSave = lastSaveMs
        if (dirty && (lastSave == null || snapshot.timestampMs - lastSave >= SAVE_INTERVAL_MS)) {
            save()
            lastSaveMs = snapshot.timestampMs
        }
        return FuelReading(lph, estimator.kmPerLiter(snapshot[Signal.SPEED], lph), basis, range)
    }

    /** The range as known now, without a new reading. */
    @Synchronized
    fun currentRange(): FuelRange = rangeEstimator.current()

    @Synchronized
    fun refill(liters: Double?, full: Boolean, tank: TankFuel): Refill =
        adjustment.check(liters, full, tankCapacityL).also { change(adjustment.apply(it, tank)) }

    /** The tank is full, but the car drove without the app: starts counting again and keeps the factor. */
    @Synchronized
    fun markFull(tank: TankFuel) = change(adjustment.apply(Refill.Start, tank))

    @Synchronized
    fun setTank(tank: TankFuel) = change(adjustment.copy(tank = tank))

    @Synchronized
    fun undoRefill() {
        adjustment.previous?.let(::change)
    }

    /** Average km/l after a change, to show it before confirming. */
    @Synchronized
    fun averageAfter(next: FuelAdjustment): Double? = rangeEstimator.current().averageKmPerLiter?.let { it / litersRatio(next) }

    @Synchronized
    fun flush() {
        rangeEstimator.flush()
        if (dirty) save()
    }

    /** The learned kilometres stay; their litres follow the new factor and fuel, so the average is right at once. */
    private fun change(next: FuelAdjustment) {
        if (next == adjustment) return
        rangeEstimator.scaleLiters(litersRatio(next))
        adjustment = next
        if (basis != FuelBasis.MEASURED) basis = estimateBasis()
        rangeEstimator.flush()
        save()
    }

    private fun litersRatio(next: FuelAdjustment): Double =
        next.factor / adjustment.factor * estimator.airKgPerLiter(adjustment.tank) / estimator.airKgPerLiter(next.tank)

    private fun onUsage(usage: FuelUsage) {
        if (basis == FuelBasis.MEASURED || adjustment.sinceFull == null) return
        adjustment = adjustment.drove(usage.distanceKm, usage.liters / adjustment.factor)
        dirty = true
    }

    private fun estimateBasis() = if (adjustment.adjusted) FuelBasis.ADJUSTED else FuelBasis.ESTIMATED

    private fun save() {
        adjustmentStore.save(adjustment)
        dirty = false
    }

    private companion object {
        const val SAVE_INTERVAL_MS = 30_000L
    }
}
