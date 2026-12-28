package io.github.eliasmeireles.obdblackbox.data.trips

import org.json.JSONArray
import org.json.JSONObject

/** Takes the vehicle identification number out of diagnostic readings before they are shared. */
object VinRemoval {
    private const val KEY = "vin"

    /** A shorter text is a bad reading, not a VIN; searching for it elsewhere would damage other values. */
    private const val MIN_LENGTH = 6

    /** One reading per line. A line that cannot be understood is left out: there is no telling what it holds. */
    fun clean(lines: List<String>): List<String> {
        val vins = mutableSetOf<String>()
        val readings = lines.mapNotNull { line -> runCatching { JSONObject(line).also { strip(it, vins) } }.getOrNull() }
        // The number may also be repeated in a field of its own, such as a text sent by the ECU.
        return readings.map { reading -> vins.fold(reading.toString()) { text, vin -> text.replace(vin, "", ignoreCase = true) } }
    }

    private fun strip(value: Any?, vins: MutableSet<String>) {
        when (value) {
            is JSONObject -> value.keys().asSequence().toList().forEach { key ->
                if (key.equals(KEY, ignoreCase = true)) {
                    value.optString(key).trim().takeIf { !value.isNull(key) && it.length >= MIN_LENGTH }?.let(vins::add)
                    value.remove(key)
                } else {
                    strip(value.opt(key), vins)
                }
            }
            is JSONArray -> (0 until value.length()).forEach { strip(value.opt(it), vins) }
        }
    }
}
