package io.github.eliasmeireles.obdblackbox.ui.diagnostics

import io.github.eliasmeireles.obdblackbox.i18n.text
import io.github.eliasmeireles.obdblackbox.R
import io.github.eliasmeireles.obdblackbox.domain.Signal
import io.github.eliasmeireles.obdblackbox.domain.SignalCodes
import io.github.eliasmeireles.obdblackbox.domain.format.formatPtOrDash
import io.github.eliasmeireles.obdblackbox.domain.obd.Pid

internal object DiagnosticLabels {
    private val extras get() = mapOf(
        "obd_standard" to (text(R.string.msg_padrao_obd) to ""),
        "distance_mil_km" to (text(R.string.msg_distancia_com_a_luz_acesa) to text(R.string.unit_distance)),
        "warmups_since_clear" to (text(R.string.msg_aquecimentos_desde_a_limpeza) to ""),
        "distance_since_clear_km" to (text(R.string.msg_distancia_desde_a_limpeza) to text(R.string.unit_distance)),
    )
    private val names get() = mapOf(
        "misfire" to text(R.string.msg_falhas_de_combustao), "fuel_system" to text(R.string.msg_sistema_de_combustivel), "components" to text(R.string.msg_componentes),
        "catalyst" to text(R.string.msg_catalisador), "heated_catalyst" to text(R.string.msg_catalisador_aquecido), "evap" to text(R.string.msg_sistema_evaporativo),
        "secondary_air" to text(R.string.msg_ar_secundario), "ac_refrigerant" to text(R.string.msg_fluido_do_ar_condicionado), "o2_sensor" to text(R.string.msg_sondas_lambda),
        "o2_heater" to text(R.string.msg_aquecedores_das_sondas), "egr" to text(R.string.msg_recirculacao_de_gases_egr),
        "open_loop_cold" to text(R.string.msg_malha_aberta_motor_frio), "closed_loop" to text(R.string.msg_malha_fechada),
        "open_loop_load" to text(R.string.msg_malha_aberta_carga), "open_loop_fault" to text(R.string.msg_malha_aberta_falha),
        "closed_loop_fault" to text(R.string.msg_malha_fechada_com_falha), "engine_off" to text(R.string.msg_motor_desligado),
        "gasoline" to text(R.string.msg_gasolina), "methanol" to text(R.string.msg_metanol), "ethanol" to text(R.string.msg_etanol),
        "diesel" to text(R.string.msg_diesel), "lpg" to text(R.string.msg_glp), "cng" to text(R.string.msg_gnv), "propane" to text(R.string.msg_propano),
        "electric" to text(R.string.msg_eletrico), "bifuel_gasoline" to text(R.string.msg_bicombustivel_gasolina),
        "bifuel_ethanol" to text(R.string.msg_bicombustivel_etanol), "bifuel_cng" to text(R.string.msg_bicombustivel_gnv),
        "hybrid_gasoline" to text(R.string.msg_hibrido_gasolina), "hybrid_ethanol" to text(R.string.msg_hibrido_etanol),
        "hybrid_diesel" to text(R.string.msg_hibrido_diesel),
    )
    fun name(key: String) = names[key] ?: key.replace('_', ' ').replaceFirstChar { it.uppercase() }
    fun value(key: String): Pair<String, String> = Signal.entries.firstOrNull { it.csvColumn == key }
        ?.let { it.label to it.unit } ?: extras[key] ?: (name(key) to "")

    /** What a value reads like: the meaning of a code, or the number. */
    fun reading(key: String, value: Double?, decimals: Int): String {
        val signal = Signal.entries.firstOrNull { it.csvColumn == key }
        return value?.let { signal?.let { s -> SignalCodes.name(s, it) } }?.let(::name)
            ?: value.formatPtOrDash(if (signal in CODED) 0 else decimals)
    }

    /** Whether the ECU listed its PIDs ([supported]) and the one of this [signal] is not there. */
    fun notReported(signal: Signal, supported: List<Int>): Boolean =
        supported.isNotEmpty() && Pid.entries.none { it.signal == signal && it.code in supported }

    private val CODED = setOf(Signal.FUEL_SYSTEM, Signal.FUEL_TYPE)
}
