package io.github.eliasmeireles.obdblackbox.service

import io.github.eliasmeireles.obdblackbox.R
import io.github.eliasmeireles.obdblackbox.data.SourceStatus
import org.junit.Assert.assertEquals
import org.junit.Test

class MonitorStateTest {
    private fun state(status: SourceStatus, hasSource: Boolean = true, uploads: Boolean = false) = monitorState(status, hasSource, uploads)

    @Test fun `it only claims to record while the car answers`() {
        val connected = SourceStatus.Connected("elm", simulatedCar = false)
        assertEquals(R.string.monitor_searching, state(SourceStatus.Connecting))
        assertEquals(R.string.monitor_searching, state(SourceStatus.Disconnected("x")))
        assertEquals(R.string.monitor_searching, state(connected))
        assertEquals(R.string.monitor_searching, state(connected.copy(bus = "error")))
        assertEquals(R.string.monitor_car_off, state(connected.copy(bus = "silent")))
        assertEquals(R.string.msg_gravando_os_dados_do_carro_no_celular, state(connected.copy(bus = "ok")))
        assertEquals(R.string.msg_gravando_e_enviando_os_dados_do_carro, state(connected.copy(bus = "ok"), uploads = true))
        assertEquals(R.string.monitor_simulation, state(SourceStatus.Simulated))
        assertEquals(R.string.monitor_simulation, state(connected.copy(simulatedCar = true, bus = "ok")))
        assertEquals(R.string.monitor_no_adapter, state(SourceStatus.Disconnected("x"), hasSource = false))
    }
}
