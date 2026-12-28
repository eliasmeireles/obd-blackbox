package io.github.eliasmeireles.obdblackbox.domain.fuel

/** What the app followed since the tank was last full. [estimatedL] is the estimate before any adjustment. */
data class TankUsage(val distanceKm: Double = 0.0, val estimatedL: Double = 0.0, val addedL: Double = 0.0)

/** What a refill would do; the refusals change nothing. */
sealed interface Refill {
    /** Litres missing or not a positive number. */
    data object InvalidLiters : Refill

    data object OverTank : Refill

    /** Too little followed since the last full tank to compare with the pump. */
    data object TooShort : Refill

    /** The pump and the estimate disagree too much: a typing mistake, or the car drove without the app. */
    data object OutOfRange : Refill

    /** First full tank: only starts the count. */
    data object Start : Refill

    data class Partial(val liters: Double) : Refill

    data class Adjust(val factor: Double) : Refill
}

/** The person's corrections to the estimate: what is in the tank and the factor learned at the pump. */
data class FuelAdjustment(
    val tank: TankFuel = TankFuel.GASOLINE,
    val factor: Double = 1.0,
    /** Null until the first full tank. */
    val sinceFull: TankUsage? = null,
    /** State before the last refill, kept up to date with the driving done since, so undoing loses nothing. */
    val previous: FuelAdjustment? = null,
) {
    val adjusted: Boolean get() = factor != 1.0

    fun drove(distanceKm: Double, estimatedL: Double): FuelAdjustment = copy(
        sinceFull = sinceFull?.let { it.copy(distanceKm = it.distanceKm + distanceKm, estimatedL = it.estimatedL + estimatedL) },
        previous = previous?.drove(distanceKm, estimatedL),
    )

    /** [liters] may be null (left blank) only on the first full tank, which does not use them. */
    fun check(liters: Double?, full: Boolean, tankCapacityL: Double): Refill {
        val starts = full && sinceFull == null
        if (liters == null) return if (starts) Refill.Start else Refill.InvalidLiters
        if (!liters.isFinite() || liters <= 0.0) return Refill.InvalidLiters
        if (liters > tankCapacityL * TANK_SLACK) return Refill.OverTank
        if (!full) return Refill.Partial(liters)
        val usage = sinceFull ?: return Refill.Start
        if (usage.distanceKm < MIN_KM || usage.estimatedL < MIN_LITERS) return Refill.TooShort
        val factor = (usage.addedL + liters) / usage.estimatedL
        return if (factor in MIN_FACTOR..MAX_FACTOR) Refill.Adjust(factor) else Refill.OutOfRange
    }

    /** The state after [refill]; a refusal returns this same state. */
    fun apply(refill: Refill, tank: TankFuel): FuelAdjustment {
        val before = copy(previous = null)
        return when (refill) {
            Refill.Start -> copy(tank = tank, sinceFull = TankUsage(), previous = before)
            is Refill.Adjust -> copy(tank = tank, factor = refill.factor, sinceFull = TankUsage(), previous = before)
            is Refill.Partial -> copy(tank = tank, sinceFull = sinceFull?.let { it.copy(addedL = it.addedL + refill.liters) }, previous = before)
            Refill.InvalidLiters, Refill.OverTank, Refill.TooShort, Refill.OutOfRange -> this
        }
    }

    companion object {
        /** The filler neck takes a little more than the nominal capacity. */
        private const val TANK_SLACK = 1.1
        const val MIN_KM = 50.0
        const val MIN_LITERS = 10.0
        private const val MIN_FACTOR = 0.6
        private const val MAX_FACTOR = 1.6
    }
}

interface FuelAdjustmentStore {
    fun load(): FuelAdjustment
    fun save(adjustment: FuelAdjustment)

    companion object {
        val NONE = object : FuelAdjustmentStore {
            override fun load() = FuelAdjustment()
            override fun save(adjustment: FuelAdjustment) = Unit
        }
    }
}
