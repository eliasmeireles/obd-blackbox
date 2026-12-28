package io.github.eliasmeireles.obdblackbox.data.fuel

import io.github.eliasmeireles.obdblackbox.domain.fuel.FuelAdjustment
import io.github.eliasmeireles.obdblackbox.domain.fuel.TankFuel
import io.github.eliasmeireles.obdblackbox.domain.fuel.TankUsage
import org.junit.Assert.assertEquals
import org.junit.Test

class FuelAdjustmentJsonTest {
    @Test fun `keeps everything, including the state to undo to`() {
        val value = FuelAdjustment(TankFuel.ETHANOL, 1.12, TankUsage(186.5, 16.8, 10.0), FuelAdjustment(sinceFull = TankUsage(412.0, 37.0)))
        assertEquals(value, FuelAdjustmentJson.decode(FuelAdjustmentJson.encode(value).toString()))
        assertEquals(FuelAdjustment(), FuelAdjustmentJson.decode(FuelAdjustmentJson.encode(FuelAdjustment()).toString()))
    }

    @Test fun `damaged data means no adjustment`() {
        listOf(null, "", "{", """{"tank":"WATER","factor":1}""", """{"tank":"HALF","factor":0}""").forEach {
            assertEquals(FuelAdjustment(), FuelAdjustmentJson.decode(it))
        }
    }
}
