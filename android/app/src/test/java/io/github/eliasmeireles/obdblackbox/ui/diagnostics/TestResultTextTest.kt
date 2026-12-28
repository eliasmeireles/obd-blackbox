package io.github.eliasmeireles.obdblackbox.ui.diagnostics

import io.github.eliasmeireles.obdblackbox.ResourceTest
import io.github.eliasmeireles.obdblackbox.TestStrings
import io.github.eliasmeireles.obdblackbox.data.elm.TestResult
import org.junit.Assert.assertEquals
import org.junit.Test

class TestResultTextTest : ResourceTest() {
    private val misfire = TestResult(0xA4, 0x0C, 132.0, null, 120.0, "")
    private val catalyst = TestResult(0x21, 0x81, 0.62, null, 0.7, "")
    private val raw = TestResult(0xE1, 0x90, 1184.0, null, 4096.0, null)

    @Test fun `results read in Portuguese`() {
        assertEquals("Falhas de combustão, cilindro 3", TestResultText.monitor(0xA4))
        assertEquals("Reprovou", TestResultText.outcome(misfire))
        assertEquals("Medido 132 · aceito até 120 · fora por 12 (10%)", TestResultText.reading(misfire))
        assertEquals("Catalisador, banco 1", TestResultText.monitor(0x21))
        assertEquals("Medido 0,62 · aceito até 0,7 · folga 0,08 (11%)", TestResultText.reading(catalyst))
        assertEquals("Medido 0,85 A · aceito 0,3 a 2 A · folga 0,55 A", TestResultText.reading(TestResult(0x42, 0x82, 0.85, 0.3, 2.0, "A")))
        assertEquals("Vapores de combustível (0,5 mm)", TestResultText.monitor(0x3C))
        assertEquals("O carro ainda não fez este teste", TestResultText.reading(TestResult(0x3C, 0x83, null, null, null, "Pa")))
    }

    @Test fun `what the app does not know is shown by its code and marked raw`() {
        assertEquals("Teste E1", TestResultText.monitor(0xE1))
        assertEquals("teste 90 · valor bruto", TestResultText.test(raw))
        assertEquals("Medido 1.184 · aceito até 4.096 · folga 2.912 (71%)", TestResultText.reading(raw))
    }

    @Test fun `results read in English`() {
        TestStrings.install("en")
        assertEquals("Oxygen sensor 2, bank 1", TestResultText.monitor(0x02))
        assertEquals("rich to lean time", TestResultText.test(TestResult(0x02, 0x05, 1.0, null, null, "s")))
        assertEquals("Measured 0.62 · accepted up to 0.7 · margin 0.08 (11%)", TestResultText.reading(catalyst))
        assertEquals("Measured 1 s · no limit", TestResultText.reading(TestResult(0x02, 0x05, 1.0, null, null, "s")))
    }
}
