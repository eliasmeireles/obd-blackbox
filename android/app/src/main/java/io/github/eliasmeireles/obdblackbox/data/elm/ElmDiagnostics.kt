package io.github.eliasmeireles.obdblackbox.data.elm

import io.github.eliasmeireles.obdblackbox.domain.SignalCodes
import io.github.eliasmeireles.obdblackbox.domain.obd.Pid
import java.io.IOException
import org.json.JSONArray
import org.json.JSONObject

/** One readiness monitor (OBD-II mode 01 PID 01): whether the car has it and whether its self-test finished. */
data class Monitor(val name: String, val available: Boolean, val complete: Boolean)

/** Freeze frame (mode 02, frame 0): the code that stored it and the values at that moment. */
data class FreezeFrame(val dtc: String?, val values: Map<String, Double>)

/** What an ECU other than the engine tells. A null list was not reported, which is not the same as no codes. */
data class OtherEcu(
    val ecuId: String,
    val answered: Boolean,
    val milOn: Boolean? = null,
    val dtcCount: Int? = null,
    val calibrationId: String? = null,
    val ecuName: String? = null,
    val stored: List<String>? = null,
    val pending: List<String>? = null,
    val permanent: List<String>? = null,
) {
    /** Without `dtcs` the ECU did not answer. */
    fun toJson(): JSONObject = JSONObject()
        .put("ecu_id", ecuId)
        .putOpt("mil_on", milOn)
        .putOpt("dtc_count", dtcCount)
        .putOpt("calibration_id", calibrationId)
        .putOpt("ecu_name", ecuName)
        .putOpt(
            "dtcs",
            if (!answered) null else JSONObject()
                .putOpt("stored", stored?.let(::JSONArray))
                .putOpt("pending", pending?.let(::JSONArray))
                .putOpt("permanent", permanent?.let(::JSONArray)),
        )
}

/**
 * Everything the engine ECU tells about its state, beyond the live values: check-engine lamp, codes, freeze
 * frame, self-tests, identification. Serialised as the server diagnostics snapshot (docs/backend-spec.md).
 */
data class DiagnosticSnapshot(
    val t: Long,
    val reason: String,
    val adapter: String?,
    val protocol: String?,
    val ecuId: String?,
    val vin: String?,
    val calibrationId: String?,
    val ecuName: String?,
    val milOn: Boolean?,
    val dtcCount: Int?,
    val monitors: List<Monitor>,
    val fuelSystem: String?,
    val supportedPids: List<Int>,
    val values: Map<String, Double>,
    val stored: List<String>?,
    val pending: List<String>?,
    val permanent: List<String>?,
    val freezeFrame: FreezeFrame?,
    /** Self-tests of the current driving cycle; here `available` means enabled in this cycle. */
    val cycleMonitors: List<Monitor> = emptyList(),
    val otherEcus: List<OtherEcu> = emptyList(),
    /** Mode 06 of the engine, sorted by [TestResult.order]: null when not read, empty when the car does not report it. */
    val testResults: List<TestResult>? = null,
    /** Results left out by [fitting]. */
    val testResultsOmitted: Int = 0,
) {
    /** Leaves out the least telling self-test results until the JSON has at most [maxBytes]. Nothing else is dropped. */
    fun fitting(maxBytes: Int): DiagnosticSnapshot {
        var fitted = this
        while (!fitted.testResults.isNullOrEmpty() && fitted.toJson().toString().toByteArray().size > maxBytes) {
            fitted = fitted.copy(testResults = fitted.testResults?.dropLast(1), testResultsOmitted = fitted.testResultsOmitted + 1)
        }
        return fitted
    }

    /** Every code of this reading, from the engine and the other ECUs, each one once. */
    val allCodes: List<String>
        get() = (listOf(stored, pending, permanent) + otherEcus.flatMap { listOf(it.stored, it.pending, it.permanent) }).flatMap { it.orEmpty() }.distinct()

    fun toJson(): JSONObject = JSONObject()
        .put("t", t)
        .put("reason", reason)
        .putOpt("adapter", adapter)
        .putOpt("protocol", protocol)
        .putOpt("ecu_id", ecuId)
        .putOpt("vin", vin)
        .putOpt("calibration_id", calibrationId)
        .putOpt("ecu_name", ecuName)
        .putOpt("mil_on", milOn)
        .putOpt("dtc_count", dtcCount)
        .put("monitors", monitorsJson(monitors))
        .put("cycle_monitors", monitorsJson(cycleMonitors))
        .putOpt("fuel_system", fuelSystem)
        .put("supported_pids", JSONArray(supportedPids.sorted().map { "%02X".format(it) }))
        .put("values", JSONObject(values))
        .put(
            "dtcs",
            JSONObject()
                .put("stored", JSONArray(stored.orEmpty()))
                .put("pending", JSONArray(pending.orEmpty()))
                .put("permanent", JSONArray(permanent.orEmpty())),
        )
        .putOpt("freeze_frame", freezeFrame?.let { JSONObject().putOpt("dtc", it.dtc).put("values", JSONObject(it.values)) })
        .putOpt("other_ecus", otherEcus.ifEmpty { null }?.let { ecus -> JSONArray(ecus.map { it.toJson() }) })
        .putOpt("test_results", testResults?.let { results -> JSONArray(results.map { it.toJson() }) })
        .putOpt("test_results_omitted", testResultsOmitted.takeIf { it > 0 })

    private fun monitorsJson(monitors: List<Monitor>) =
        JSONArray(monitors.map { JSONObject().put("name", it.name).put("available", it.available).put("complete", it.complete) })
}

/** Reads a [DiagnosticSnapshot] through [Elm327]. Only reads: nothing here clears or changes the ECU. */
object ElmDiagnostics {
    /** Mode 01 PIDs that describe the car's state rather than the engine's moment, with their snapshot names. */
    private val EXTRA: Map<Int, Pair<String, (IntArray) -> Double>> = mapOf(
        0x1C to ("obd_standard" to { d -> d[0].toDouble() }),
        0x21 to ("distance_mil_km" to { d -> word(d) }),
        0x30 to ("warmups_since_clear" to { d -> d[0].toDouble() }),
        0x31 to ("distance_since_clear_km" to { d -> word(d) }),
    )
    private val EXTRA_LENGTH = mapOf(0x1C to 1, 0x21 to 2, 0x30 to 1, 0x31 to 2)

    /** Live signals that the snapshot also carries. */
    private val LIVE = listOf(Pid.RUN_TIME, Pid.BAROMETRIC, Pid.O2_B1S2, Pid.RELATIVE_THROTTLE, Pid.THROTTLE_B, Pid.PEDAL_E)

    private val SPARK_MONITORS = listOf("catalyst", "heated_catalyst", "evap", "secondary_air", "ac_refrigerant", "o2_sensor", "o2_heater", "egr")

    fun read(elm: Elm327, supported: Set<Int>, adapter: String?, reason: String, clock: () -> Long): DiagnosticSnapshot {
        val status = if (0x01 in supported) elm.readPid(0x01, 4) else null
        val cycle = if (0x41 in supported) elm.readPid(0x41, 4) else null
        val fuel = if (0x03 in supported) elm.readPid(0x03, 2) else null
        val values = buildMap {
            for ((pid, entry) in EXTRA) {
                if (pid !in supported) continue
                val data = elm.readPid(pid, EXTRA_LENGTH.getValue(pid)) ?: continue
                put(entry.first, entry.second(data))
            }
            for (pid in LIVE) {
                if (pid.code !in supported) continue
                val data = elm.readPid(pid.code) ?: continue
                put(pid.signal.csvColumn, pid.decode(data))
            }
        }
        val frameTrigger = elm.readFreezeFrameTrigger()
        val frame = frameTrigger?.let { dtc ->
            val frameValues = buildMap {
                for (pid in Pid.entries) {
                    if (pid.code !in supported) continue
                    val data = elm.readFreezeFrame(pid.code, pid.dataBytes) ?: continue
                    put(pid.signal.csvColumn, pid.decode(data))
                }
            }
            FreezeFrame(dtc, frameValues)
        }
        return DiagnosticSnapshot(
            t = clock(),
            reason = reason,
            adapter = adapter,
            protocol = elm.protocol,
            ecuId = elm.engineEcu,
            vin = elm.readVehicleInfo(0x02),
            calibrationId = elm.readVehicleInfo(0x04),
            ecuName = elm.readVehicleInfo(0x0A),
            milOn = status?.let { it[0] and 0x80 != 0 },
            dtcCount = status?.let { it[0] and 0x7F },
            monitors = status?.let(::monitors).orEmpty(),
            fuelSystem = fuel?.let { SignalCodes.FUEL_SYSTEM[it[0]] },
            supportedPids = supported.toList(),
            values = values,
            stored = elm.readDtcs(3),
            pending = elm.readDtcs(7),
            permanent = elm.readDtcs(0x0A),
            freezeFrame = frame,
            cycleMonitors = cycle?.let(::monitors).orEmpty(),
        )
    }

    /**
     * Lamp, codes and identification of an ECU other than the engine. Two short visits, with the engine back in between.
     * The codes are asked twice when they do not come: the adapter adapts its waiting time to the engine's replies.
     */
    fun readOther(elm: Elm327, ecu: String): OtherEcu {
        fun codes(mode: Int) = elm.readDtcs(mode, silenceIsNone = false)
        val state = visit(elm, ecu) {
            val status = elm.readPid(0x01, 4)
            OtherEcu(
                ecuId = ecu,
                answered = true,
                milOn = status?.let { it[0] and 0x80 != 0 },
                dtcCount = status?.let { it[0] and 0x7F },
                stored = codes(3) ?: codes(3),
                pending = codes(7) ?: codes(7),
                permanent = codes(0x0A),
            )
        }
        if (state == null || listOf(state.milOn, state.stored, state.pending, state.permanent).all { it == null }) return OtherEcu(ecu, answered = false)
        return visit(elm, ecu) { state.copy(calibrationId = elm.readVehicleInfo(0x04), ecuName = elm.readVehicleInfo(0x0A)) } ?: state
    }

    private fun <T> visit(elm: Elm327, ecu: String, read: () -> T): T? = try {
        elm.fromEcu(ecu, read)
    } catch (_: IOException) {
        null
    }

    /** PID 01 (since the codes were cleared) or 41 (this driving cycle) bytes B–D: availability and incompleteness bits of each self-test (SAE J1979). */
    fun monitors(status: IntArray): List<Monitor> {
        if (status.size < 4) return emptyList()
        val (b, c, d) = Triple(status[1], status[2], status[3])
        val common = listOf("misfire", "fuel_system", "components").mapIndexed { bit, name ->
            Monitor(name, available = b and (1 shl bit) != 0, complete = b and (1 shl (bit + 4)) == 0)
        }
        val compression = b and 0x08 != 0
        if (compression) return common
        val spark = SPARK_MONITORS.mapIndexed { bit, name -> Monitor(name, available = c and (1 shl bit) != 0, complete = d and (1 shl bit) == 0) }
        return common + spark
    }

    private fun word(data: IntArray) = (data[0] shl 8 or data[1]).toDouble()
}
