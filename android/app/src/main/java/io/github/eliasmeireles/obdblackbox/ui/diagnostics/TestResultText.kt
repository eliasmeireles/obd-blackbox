package io.github.eliasmeireles.obdblackbox.ui.diagnostics

import io.github.eliasmeireles.obdblackbox.R
import io.github.eliasmeireles.obdblackbox.data.elm.TestResult
import io.github.eliasmeireles.obdblackbox.i18n.TextResources
import io.github.eliasmeireles.obdblackbox.i18n.text
import java.math.BigDecimal
import java.math.MathContext
import java.text.NumberFormat
import kotlin.math.abs
import kotlin.math.roundToInt

/** What a self-test result reads like, with the names SAE J1979 gives; anything else is shown by its code. */
internal object TestResultText {
    private val EVAP_LEAK_MM = listOf(3.8, 2.3, 1.0, 0.5)
    private val TESTS = listOf(
        R.string.test_result_t01, R.string.test_result_t02, R.string.test_result_t03, R.string.test_result_t04, R.string.test_result_t05, R.string.test_result_t06,
        R.string.test_result_t07, R.string.test_result_t08, R.string.test_result_t09, R.string.test_result_t0a, R.string.test_result_t0b, R.string.test_result_t0c,
    )

    fun monitor(id: Int): String = when (id) {
        in 0x01..0x10 -> sensor(R.string.test_result_sensor, id - 0x01)
        in 0x21..0x24 -> bank(R.string.test_result_catalyst, id - 0x21)
        in 0x31..0x34 -> bank(R.string.test_result_egr, id - 0x31)
        in 0x35..0x38 -> bank(R.string.test_result_vvt, id - 0x35)
        in 0x39..0x3C -> text(R.string.test_result_evap, number(EVAP_LEAK_MM[id - 0x39]))
        0x3D -> text(R.string.test_result_purge)
        in 0x41..0x50 -> sensor(R.string.test_result_heater, id - 0x41)
        in 0x61..0x64 -> bank(R.string.test_result_heated_catalyst, id - 0x61)
        in 0x71..0x74 -> text(R.string.test_result_air, "${id - 0x70}")
        in 0x81..0x84 -> bank(R.string.test_result_fuel, id - 0x81)
        0x85, 0x86 -> bank(R.string.test_result_boost, id - 0x85)
        0x90, 0x91 -> bank(R.string.test_result_nox_absorber, id - 0x90)
        0x98, 0x99 -> bank(R.string.test_result_nox_catalyst, id - 0x98)
        0xA1 -> text(R.string.test_result_misfire)
        in 0xA2..0xAD -> text(R.string.test_result_misfire_cylinder, "${id - 0xA1}")
        0xB0, 0xB1 -> bank(R.string.test_result_particulate, id - 0xB0)
        else -> text(R.string.test_result_unknown, "%02X".format(id))
    }

    /** The test, marking numbers whose unit is not known. */
    fun test(result: TestResult): String {
        val name = TESTS.getOrNull(result.test - 1)?.let { text(it) } ?: text(R.string.test_result_test, "%02X".format(result.test))
        return if (result.unit == null) "$name · ${text(R.string.test_result_raw)}" else name
    }

    fun outcome(result: TestResult): String = text(
        when (result.passed) { true -> R.string.test_result_passed; false -> R.string.test_result_failed; null -> R.string.test_result_pending },
    )

    fun reading(result: TestResult): String {
        val value = result.value ?: return text(R.string.test_result_pending_note)
        fun measure(number: Double) = number(number) + result.unit.orEmpty().let { if (it.isEmpty()) "" else " $it" }
        val (min, max) = result.min to result.max
        val limits = when {
            min != null && max != null -> text(R.string.test_result_range, number(min), measure(max))
            max != null -> text(R.string.test_result_up_to, measure(max))
            min != null -> text(R.string.test_result_from, measure(min))
            else -> null
        }
        val parts = mutableListOf(text(R.string.test_result_measured, measure(value)))
        parts += limits?.let { text(R.string.test_result_accepts, it) } ?: text(R.string.test_result_no_limit)
        result.margin?.let { margin ->
            val share = result.marginOfLimit?.let { " (${abs(it * 100).roundToInt()}%)" }.orEmpty()
            parts += text(if (margin < 0) R.string.test_result_beyond else R.string.test_result_margin, measure(abs(margin)) + share)
        }
        return parts.joinToString(" · ")
    }

    private fun sensor(name: Int, index: Int) = text(name, "${index % 4 + 1}", "${index / 4 + 1}")

    private fun bank(name: Int, index: Int) = text(R.string.test_result_bank, text(name), "${index + 1}")

    /** Up to 5 significant digits, enough to tell apart any two 16-bit readings that matter. */
    private fun number(value: Double): String = NumberFormat.getInstance(TextResources.locale()).apply { maximumFractionDigits = 10 }
        .format(BigDecimal(value).round(MathContext(5)))
}
