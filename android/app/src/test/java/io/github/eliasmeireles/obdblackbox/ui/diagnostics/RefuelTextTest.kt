package io.github.eliasmeireles.obdblackbox.ui.diagnostics

import io.github.eliasmeireles.obdblackbox.ResourceTest
import io.github.eliasmeireles.obdblackbox.TestStrings
import io.github.eliasmeireles.obdblackbox.domain.fuel.FuelAdjustment
import io.github.eliasmeireles.obdblackbox.domain.fuel.Refill
import io.github.eliasmeireles.obdblackbox.domain.fuel.TankUsage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class RefuelTextTest : ResourceTest() {
    @Test fun `typed litres accept comma and refuse text`() {
        assertEquals(41.5, parseLiters(" 41,5 ")!!, 0.0)
        assertEquals(null, parseLiters("  "))
        assertTrue(parseLiters("4l")!!.isNaN())
    }

    @Test fun `the outcome explains the effect or the refusal in both languages`() {
        val adjustment = FuelAdjustment(sinceFull = TankUsage(412.0, 37.0))
        val refill = adjustment.check(41.5, true, 50.0)
        assertEquals("O ajuste do consumo passa a +12%. A média vai de 11,1 para 9,9 km/l.", outcome(refill, adjustment, 50.0, 9.9, 11.1))
        assertEquals("Não cabe no tanque de 50 L. Confira o valor.", outcome(Refill.OverTank, adjustment, 50.0, null, null))
        assertEquals("-5%", signedPercent(0.95))
        TestStrings.install("en")
        assertEquals("The consumption adjustment becomes +12%.", outcome(refill, adjustment, 50.0, null, null))
        assertTrue(outcome(Refill.TooShort, adjustment, 50.0, null, null).contains("50 km and 10 L"))
    }
}
