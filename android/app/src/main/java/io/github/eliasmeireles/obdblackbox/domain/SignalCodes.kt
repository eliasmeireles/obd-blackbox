package io.github.eliasmeireles.obdblackbox.domain

/** Signals whose value is a code of SAE J1979, not a quantity, and the stable name of each code. */
object SignalCodes {
    /** Code 4 is one state for two causes: high load or fuel cut while slowing down. */
    const val LOAD_OR_FUEL_CUT = 4
    val FUEL_SYSTEM = mapOf(
        0 to "engine_off", 1 to "open_loop_cold", 2 to "closed_loop", LOAD_OR_FUEL_CUT to "open_loop_load", 8 to "open_loop_fault", 16 to "closed_loop_fault",
    )
    val FUEL_TYPE = mapOf(
        1 to "gasoline", 2 to "methanol", 3 to "ethanol", 4 to "diesel", 5 to "lpg", 6 to "cng", 7 to "propane", 8 to "electric",
        9 to "bifuel_gasoline", 11 to "bifuel_ethanol", 13 to "bifuel_cng", 17 to "hybrid_gasoline", 18 to "hybrid_ethanol", 19 to "hybrid_diesel",
    )

    private val names = mapOf(Signal.FUEL_SYSTEM to FUEL_SYSTEM, Signal.FUEL_TYPE to FUEL_TYPE)

    fun isCode(signal: Signal?): Boolean = signal in names

    /** The code written as [name], the way back of the function below. */
    fun code(signal: Signal, name: String): Int? = names[signal]?.entries?.firstOrNull { it.value == name }?.key

    /** The name of the code in [value]; null for quantities and for codes outside the tables. */
    fun name(signal: Signal, value: Double): String? = names[signal]?.get(value.toInt())
}
