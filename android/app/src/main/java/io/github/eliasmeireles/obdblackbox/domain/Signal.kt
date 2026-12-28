package io.github.eliasmeireles.obdblackbox.domain

import io.github.eliasmeireles.obdblackbox.i18n.text
import io.github.eliasmeireles.obdblackbox.R

enum class SignalGroup(private val labelId: Int) {
    ENGINE(R.string.msg_motor),
    MIXTURE(R.string.msg_mistura),
    INTAKE(R.string.msg_admissao),
    ELECTRICAL(R.string.msg_eletrica),
    VEHICLE(R.string.msg_veiculo);

    val label: String get() = text(labelId)
}

enum class Signal(
    private val labelId: Int,
    private val unitId: Int,
    val csvColumn: String,
    val decimals: Int,
    val group: SignalGroup,
) {
    SPEED(R.string.msg_velocidade, R.string.unit_speed, "speed_kmh", 0, SignalGroup.VEHICLE),
    RPM(R.string.msg_rotacao, R.string.unit_rpm, "rpm", 0, SignalGroup.ENGINE),
    COOLANT_TEMP(R.string.msg_temperatura_do_motor, R.string.unit_temperature, "coolant_c", 0, SignalGroup.ENGINE),
    ENGINE_LOAD(R.string.msg_carga, R.string.unit_percent, "load_pct", 0, SignalGroup.ENGINE),
    TIMING_ADVANCE(R.string.msg_avanco_de_ignicao, R.string.unit_degrees, "timing_deg", 1, SignalGroup.ENGINE),
    PEDAL(R.string.msg_pedal, R.string.unit_percent, "pedal_pct", 0, SignalGroup.INTAKE),
    THROTTLE(R.string.msg_borboleta, R.string.unit_percent, "throttle_pct", 0, SignalGroup.INTAKE),
    COMMANDED_THROTTLE(R.string.msg_borboleta_comandada, R.string.unit_percent, "cmd_throttle_pct", 0, SignalGroup.INTAKE),
    MAP(R.string.msg_pressao_do_coletor, R.string.unit_pressure, "map_kpa", 0, SignalGroup.INTAKE),
    INTAKE_TEMP(R.string.msg_temperatura_do_ar, R.string.unit_temperature, "intake_c", 0, SignalGroup.INTAKE),
    SHORT_FUEL_TRIM(R.string.msg_correcao_curta_stft, R.string.unit_percent, "stft_pct", 1, SignalGroup.MIXTURE),
    LONG_FUEL_TRIM(R.string.msg_correcao_longa_ltft, R.string.unit_percent, "ltft_pct", 1, SignalGroup.MIXTURE),
    O2_B1S1(R.string.msg_sonda_lambda_b1s1, R.string.unit_voltage, "o2_b1s1_v", 2, SignalGroup.MIXTURE),
    O2_B1S2(R.string.msg_sonda_depois_do_catalisador, R.string.unit_voltage, "o2_b1s2_v", 2, SignalGroup.MIXTURE),
    MODULE_VOLTAGE(R.string.msg_tensao, R.string.unit_voltage, "voltage_v", 1, SignalGroup.ELECTRICAL),
    FUEL_LEVEL(R.string.msg_combustivel_no_tanque, R.string.unit_percent, "fuel_level_pct", 0, SignalGroup.VEHICLE),
    FUEL_SYSTEM(R.string.msg_estado_da_mistura, R.string.unit_none, "fuel_system", 0, SignalGroup.MIXTURE),
    COMMANDED_LAMBDA(R.string.msg_mistura_pedida, R.string.unit_lambda, "cmd_lambda", 2, SignalGroup.MIXTURE),
    RUN_TIME(R.string.msg_tempo_de_motor_ligado, R.string.unit_seconds, "run_time_s", 0, SignalGroup.ENGINE),
    ABSOLUTE_LOAD(R.string.msg_carga_absoluta, R.string.unit_percent, "abs_load_pct", 0, SignalGroup.ENGINE),
    OIL_TEMP(R.string.msg_temperatura_do_oleo, R.string.unit_temperature, "oil_c", 0, SignalGroup.ENGINE),
    PEDAL_E(R.string.msg_pedal_e, R.string.unit_percent, "pedal_e_pct", 0, SignalGroup.INTAKE),
    RELATIVE_THROTTLE(R.string.msg_borboleta_relativa, R.string.unit_percent, "relative_throttle_pct", 0, SignalGroup.INTAKE),
    THROTTLE_B(R.string.msg_borboleta_b, R.string.unit_percent, "throttle_b_pct", 0, SignalGroup.INTAKE),
    BAROMETRIC(R.string.msg_pressao_atmosferica, R.string.unit_pressure, "baro_kpa", 0, SignalGroup.INTAKE),
    AIR_FLOW(R.string.msg_fluxo_de_ar, R.string.unit_air_flow, "maf_gs", 1, SignalGroup.INTAKE),
    AMBIENT_TEMP(R.string.msg_temperatura_externa, R.string.unit_temperature, "ambient_c", 0, SignalGroup.VEHICLE),
    FUEL_RATE(R.string.msg_consumo_medido, R.string.unit_fuel_rate, "fuel_rate_lph", 1, SignalGroup.VEHICLE),
    FUEL_TYPE(R.string.msg_tipo_de_combustivel, R.string.unit_none, "fuel_type", 0, SignalGroup.VEHICLE),
    ETHANOL(R.string.msg_teor_de_etanol, R.string.unit_percent, "ethanol_pct", 0, SignalGroup.VEHICLE),
    ODOMETER(R.string.msg_hodometro, R.string.unit_distance, "odometer_km", 1, SignalGroup.VEHICLE);

    val unit: String get() = text(unitId)
    val label: String get() = text(labelId)
}
