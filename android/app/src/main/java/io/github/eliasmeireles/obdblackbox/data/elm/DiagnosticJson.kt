package io.github.eliasmeireles.obdblackbox.data.elm

import org.json.JSONArray
import org.json.JSONObject

/** Keeps the original object for upload, including fields added by newer bridges. */
data class ReceivedDiagnostic(val json: String, val snapshot: DiagnosticSnapshot) {
    companion object {
        fun parse(raw: String): ReceivedDiagnostic {
            val obj = JSONObject(raw)
            require(obj.getLong("t") > 0)
            val dtcs = obj.optJSONObject("dtcs")
            val frame = obj.optJSONObject("freeze_frame")
            return ReceivedDiagnostic(raw, DiagnosticSnapshot(
                t = obj.getLong("t"), reason = obj.getString("reason"),
                adapter = obj.text("adapter"), protocol = obj.text("protocol"), ecuId = obj.text("ecu_id"),
                vin = obj.text("vin"), calibrationId = obj.text("calibration_id"), ecuName = obj.text("ecu_name"),
                milOn = obj.milOn(),
                dtcCount = obj.dtcCount(),
                monitors = obj.optJSONArray("monitors").monitors(),
                fuelSystem = obj.text("fuel_system"),
                supportedPids = obj.optJSONArray("supported_pids").strings().mapNotNull { it.toIntOrNull(16) },
                values = obj.optJSONObject("values").numbers(),
                stored = dtcs?.optJSONArray("stored")?.strings(), pending = dtcs?.optJSONArray("pending")?.strings(),
                permanent = dtcs?.optJSONArray("permanent")?.strings(),
                freezeFrame = frame?.let { FreezeFrame(it.text("dtc"), it.optJSONObject("values").numbers()) },
                cycleMonitors = obj.optJSONArray("cycle_monitors").monitors(),
                otherEcus = obj.optJSONArray("other_ecus").otherEcus(),
                testResults = obj.optJSONArray("test_results")?.let { list -> List(list.length()) { TestResult.parse(list.optJSONArray(it)) }.filterNotNull() },
                testResultsOmitted = obj.optInt("test_results_omitted"),
            ))
        }
    }
}

private fun JSONObject.milOn(): Boolean? = if (isNull("mil_on")) null else getBoolean("mil_on")
private fun JSONObject.dtcCount(): Int? = if (isNull("dtc_count")) null else getInt("dtc_count")
private fun JSONArray?.otherEcus(): List<OtherEcu> = List(this?.length() ?: 0) { i ->
    val obj = this!!.getJSONObject(i)
    val dtcs = obj.optJSONObject("dtcs")
    OtherEcu(
        ecuId = obj.getString("ecu_id"), answered = dtcs != null, milOn = obj.milOn(), dtcCount = obj.dtcCount(),
        calibrationId = obj.text("calibration_id"), ecuName = obj.text("ecu_name"),
        stored = dtcs?.optJSONArray("stored")?.strings(), pending = dtcs?.optJSONArray("pending")?.strings(),
        permanent = dtcs?.optJSONArray("permanent")?.strings(),
    )
}
private fun JSONObject.text(key: String): String? = if (isNull(key)) null else optString(key).takeIf { it.isNotEmpty() }
private fun JSONArray?.strings(): List<String> = List(this?.length() ?: 0) { this!!.getString(it) }
private fun JSONArray?.monitors(): List<Monitor> = List(this?.length() ?: 0) { i ->
    this!!.getJSONObject(i).let { Monitor(it.getString("name"), it.getBoolean("available"), it.getBoolean("complete")) }
}
private fun JSONObject?.numbers(): Map<String, Double> = this?.let { obj ->
    obj.keys().asSequence().mapNotNull { key -> obj.optDouble(key).takeIf { it.isFinite() }?.let { key to it } }.toMap()
}.orEmpty()
