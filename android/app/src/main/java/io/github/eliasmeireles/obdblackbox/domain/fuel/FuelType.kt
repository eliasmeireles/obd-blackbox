package io.github.eliasmeireles.obdblackbox.domain.fuel

import io.github.eliasmeireles.obdblackbox.R
import io.github.eliasmeireles.obdblackbox.i18n.text

/** Air burnt per litre (stoichiometric air-fuel ratio x density) is what separates one fuel from another here. */
private const val PURE_GASOLINE_AIR = 14.7 * 0.745
private const val DIESEL_AIR = 14.5 * 0.832

/** Brazilian pump ethanol carries about 7 % of water in mass, which burns no air. */
private const val PUMP_ETHANOL_AIR = 9.0 * 0.932 * 0.809

/** Ethanol in Brazilian gasoline, % in volume. By law it moves around 30 (32 since August 2026): under 1 % of difference. */
private const val GASOLINE_ETHANOL_PERCENT = 30.0
private const val BRAZIL_GASOLINE_AIR =
    (1 - GASOLINE_ETHANOL_PERCENT / 100) * PURE_GASOLINE_AIR + GASOLINE_ETHANOL_PERCENT / 100 * 9.0 * 0.789

enum class FuelType(private val labelId: Int) {
    GASOLINE(R.string.msg_gasolina),
    ETHANOL(R.string.msg_etanol),
    FLEX(R.string.msg_flex),
    DIESEL(R.string.msg_diesel);

    val label: String get() = text(labelId)

    /** Kilograms of air burnt per litre; the [ethanolPercent] told by the car wins over what the person chose. */
    fun airKgPerLiter(tank: TankFuel = TankFuel.GASOLINE, ethanolPercent: Double? = null): Double {
        if (this == DIESEL) return DIESEL_AIR
        val chosen = when (this) {
            ETHANOL -> TankFuel.ETHANOL
            FLEX -> tank
            else -> TankFuel.GASOLINE
        }
        return blendAir((ethanolPercent ?: chosen.ethanolPercent).coerceIn(0.0, 100.0))
    }

    private fun blendAir(ethanol: Double): Double =
        if (ethanol <= GASOLINE_ETHANOL_PERCENT) {
            PURE_GASOLINE_AIR + (BRAZIL_GASOLINE_AIR - PURE_GASOLINE_AIR) * ethanol / GASOLINE_ETHANOL_PERCENT
        } else {
            BRAZIL_GASOLINE_AIR + (PUMP_ETHANOL_AIR - BRAZIL_GASOLINE_AIR) *
                (ethanol - GASOLINE_ETHANOL_PERCENT) / (100.0 - GASOLINE_ETHANOL_PERCENT)
        }
}

/** What is in the tank of a flex car now. */
enum class TankFuel(private val labelId: Int, val ethanolPercent: Double) {
    GASOLINE(R.string.msg_gasolina, GASOLINE_ETHANOL_PERCENT),
    HALF(R.string.msg_metade_de_cada, (GASOLINE_ETHANOL_PERCENT + 100.0) / 2),
    ETHANOL(R.string.msg_etanol, 100.0);

    val label: String get() = text(labelId)
}
