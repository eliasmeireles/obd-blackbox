package io.github.eliasmeireles.obdblackbox.data.elm

import java.io.IOException
import java.math.BigDecimal
import java.math.MathContext
import kotlin.math.abs
import org.json.JSONArray
import org.json.JSONObject

/**
 * One self-test result (OBD-II mode 06): what the car measured in [test] of [monitor] and the limits it accepts.
 * Without [value] the car has not run the test yet; a missing limit is an open one; without [unit] the numbers are raw.
 */
data class TestResult(val monitor: Int, val test: Int, val value: Double?, val min: Double?, val max: Double?, val unit: String?) {
    /** Distance to the closest limit, negative when it was crossed; null without a value or without limits. */
    val margin: Double? get() = value?.let { v -> listOfNotNull(min?.let { v - it }, max?.let { it - v }).minOrNull() }

    val passed: Boolean? get() = value?.let { (margin ?: 0.0) >= 0 }

    /** [margin] as a fraction of the only limit; null when there are two limits or it is zero. */
    val marginOfLimit: Double? get() {
        val limit = if (min == null) max else min.takeIf { max == null }
        return if (limit == null || limit == 0.0) null else margin?.let { it / abs(limit) }
    }

    /** Failed first, then the closest to a limit; results that say nothing about a limit come last. */
    internal val order: Double get() {
        val margin = margin ?: return if (value == null) Double.MAX_VALUE else Double.MAX_VALUE / 2
        if (margin < 0) return -1.0
        val range = if (min != null && max != null) max - min else 0.0
        return marginOfLimit ?: if (range > 0) margin / range else if (margin == 0.0) 0.0 else 1.0
    }

    fun toJson(): JSONArray = JSONArray().put("%02X".format(monitor)).put("%02X".format(test))
        .put(value ?: JSONObject.NULL).put(min ?: JSONObject.NULL).put(max ?: JSONObject.NULL).put(unit ?: JSONObject.NULL)

    companion object {
        /** Null for an item in another format, so a newer bridge does not lose the whole reading. */
        fun parse(item: JSONArray?): TestResult? {
            fun number(index: Int) = item?.optDouble(index)?.takeIf { it.isFinite() }
            return TestResult(
                monitor = item?.optString(0)?.toIntOrNull(16) ?: return null,
                test = item.optString(1).toIntOrNull(16) ?: return null,
                value = number(2), min = number(3), max = number(4),
                unit = if (item.isNull(5)) null else item.optString(5),
            )
        }
    }
}

/** Reads mode 06 of the engine ECU on CAN. Only reads. */
class SelfTestReader(private val elm: Elm327, private val trace: ElmTrace) {
    /** Null when the results could not be read; empty when the ECU does not report them. */
    fun read(): List<TestResult>? {
        if (elm.protocol !in CAN) return null
        val results = mutableListOf<TestResult>()
        var monitors = emptyList<Int>()
        try {
            monitors = monitors() ?: return null
            var silent = 0
            for (monitor in monitors) {
                val read = results(monitor)
                if (read != null) results += read
                silent = if (read == null) silent + 1 else 0
                if (silent == GIVE_UP_AFTER) break
            }
        } catch (e: IOException) {
            trace.log("! self-test results interrupted: ${e.message}")
            // Takes the late reply, so that the next request does not get it.
            runCatching { elm.send("ATI") }.onFailure { if (it is InterruptedException) throw it }
            if (results.isEmpty()) return null
        }
        if (monitors.isNotEmpty() && results.isEmpty()) return null
        return results.sortedBy { it.order }
    }

    /** Monitors the ECU reports, 32 per request; null when the reply says nothing about them. */
    private fun monitors(): List<Int>? {
        val found = mutableListOf<Int>()
        for (base in 0x00..0xE0 step RANGE) {
            if (base > 0 && base !in found) break
            val reply = elm.obd("06%02X".format(base))
            val payload = reply.payloads.singleOrNull()?.takeIf { it.size >= 6 && it[0] == REPLY && it[1] == base }
            if (payload == null) {
                if (base > 0) break
                return if (reply.error.orEmpty().let { "NO DATA" in it || "7F 06" in it }) emptyList() else null
            }
            found += ElmResponse.supportedPids(base, payload.copyOfRange(2, 6))
        }
        return found.filter { it % RANGE != 0 }
    }

    /** A reply that lost a frame, or mixes two ECUs, would shift every value: only a complete one counts. */
    private fun results(monitor: Int): List<TestResult>? {
        val reply = elm.obd("06%02X".format(monitor))
        val records = reply.payloads.singleOrNull()?.takeIf { it[0] == REPLY && it.size > 1 && (it.size - 1) % RECORD == 0 }
            ?.drop(1)?.chunked(RECORD)?.takeIf { all -> all.all { it[0] == monitor } }
        if (records == null) trace.log("! self-test %02X discarded: ${reply.error ?: "incomplete reply"}".format(monitor))
        return records?.map(::decode)
    }

    companion object {
        private val CAN = setOf("6", "7", "8", "9")
        private const val REPLY = 0x46
        private const val RANGE = 0x20
        private const val RECORD = 9
        private const val GIVE_UP_AFTER = 3

        /** `<monitor> <test> <unit and scaling> <value> <min> <max>`, the last three with two bytes each. */
        internal fun decode(record: List<Int>): TestResult {
            val scaling = record[2]
            // SAE J1979: scalings from 80 on are signed.
            val signed = scaling >= 0x80
            fun word(at: Int) = (record[at] shl 8 or record[at + 1]).let { if (signed && it > 0x7FFF) it - 0x10000 else it }
            val (value, min, max) = Triple(word(3), word(5), word(7))
            val unit = UnitScaling.of(scaling)
            fun scaled(raw: Int) = unit?.scale(raw) ?: raw.toDouble()
            val done = value != 0 || min != 0 || max != 0
            return TestResult(
                monitor = record[0], test = record[1],
                value = if (done) scaled(value) else null,
                min = if (done && min != (if (signed) -0x8000 else 0)) scaled(min) else null,
                max = if (done && max != (if (signed) 0x7FFF else 0xFFFF)) scaled(max) else null,
                unit = unit?.symbol,
            )
        }
    }
}

/** Unit and scaling IDs of SAE J1979. IDs that could not be confirmed are left out on purpose: they are shown raw. */
internal class UnitScaling private constructor(val symbol: String, factor: String, offset: String = "0") {
    private val factor = BigDecimal(factor)
    private val offset = BigDecimal(offset)

    fun scale(raw: Int): Double = BigDecimal(raw).multiply(factor).add(offset).round(MathContext(6)).toDouble()

    companion object {
        fun of(id: Int): UnitScaling? = TABLE[id]

        private val TABLE = mapOf(
            0x01 to UnitScaling("", "1"), 0x02 to UnitScaling("", "0.1"), 0x03 to UnitScaling("", "0.01"),
            0x04 to UnitScaling("", "0.001"), 0x05 to UnitScaling("", "0.0000305"), 0x06 to UnitScaling("", "0.000305"),
            0x07 to UnitScaling("rpm", "0.25"), 0x08 to UnitScaling("km/h", "0.01"), 0x09 to UnitScaling("km/h", "1"),
            0x0A to UnitScaling("mV", "0.122"), 0x0B to UnitScaling("V", "0.001"), 0x0C to UnitScaling("V", "0.01"),
            0x0D to UnitScaling("mA", "0.00390625"), 0x0E to UnitScaling("A", "0.001"), 0x0F to UnitScaling("A", "0.01"),
            0x10 to UnitScaling("ms", "1"), 0x11 to UnitScaling("ms", "100"), 0x12 to UnitScaling("s", "1"),
            0x13 to UnitScaling("mΩ", "1"), 0x14 to UnitScaling("Ω", "1"), 0x15 to UnitScaling("kΩ", "1"),
            0x16 to UnitScaling("°C", "0.1", "-40"),
            0x17 to UnitScaling("kPa", "0.01"), 0x18 to UnitScaling("kPa", "0.0117"), 0x19 to UnitScaling("kPa", "0.079"),
            0x1A to UnitScaling("kPa", "1"), 0x1B to UnitScaling("kPa", "10"),
            0x1C to UnitScaling("°", "0.01"), 0x1D to UnitScaling("°", "0.5"),
            0x1E to UnitScaling("λ", "0.0000305"), 0x1F to UnitScaling("", "0.05"), 0x20 to UnitScaling("", "0.00390625"),
            0x21 to UnitScaling("mHz", "1"), 0x22 to UnitScaling("Hz", "1"), 0x23 to UnitScaling("kHz", "1"),
            0x24 to UnitScaling("", "1"), 0x25 to UnitScaling("km", "1"), 0x26 to UnitScaling("mV/ms", "0.1"),
            0x27 to UnitScaling("g/s", "0.01"), 0x28 to UnitScaling("g/s", "1"), 0x29 to UnitScaling("Pa/s", "0.25"),
            0x2A to UnitScaling("kg/h", "0.001"), 0x2F to UnitScaling("%", "0.01"), 0x30 to UnitScaling("%", "0.001526"),
            0x31 to UnitScaling("L", "0.001"), 0x33 to UnitScaling("λ", "0.00024414"), 0x34 to UnitScaling("min", "1"),
            0x35 to UnitScaling("ms", "10"), 0x36 to UnitScaling("g", "0.01"), 0x37 to UnitScaling("g", "0.1"),
            0x38 to UnitScaling("g", "1"), 0x39 to UnitScaling("%", "0.01", "-327.68"),
            0x81 to UnitScaling("", "1"), 0x82 to UnitScaling("", "0.1"), 0x83 to UnitScaling("", "0.01"),
            0x84 to UnitScaling("", "0.001"), 0x85 to UnitScaling("", "0.0000305"), 0x86 to UnitScaling("", "0.000305"),
            0x8A to UnitScaling("mV", "0.122"), 0x8B to UnitScaling("V", "0.001"), 0x8C to UnitScaling("V", "0.01"),
            0x8D to UnitScaling("mA", "0.00390625"), 0x8E to UnitScaling("A", "0.001"), 0x90 to UnitScaling("ms", "1"),
            0x96 to UnitScaling("°C", "0.1"), 0x9C to UnitScaling("°", "0.01"), 0x9D to UnitScaling("°", "0.5"),
            0xA8 to UnitScaling("g/s", "1"), 0xA9 to UnitScaling("Pa/s", "0.25"),
            0xAF to UnitScaling("%", "0.01"), 0xB0 to UnitScaling("%", "0.003052"),
            0xFC to UnitScaling("kPa", "0.01"), 0xFD to UnitScaling("kPa", "0.001"), 0xFE to UnitScaling("Pa", "0.25"),
        )
    }
}
