package io.github.eliasmeireles.obdblackbox.session

import io.github.eliasmeireles.obdblackbox.ResourceTest
import io.github.eliasmeireles.obdblackbox.data.SourceKind
import io.github.eliasmeireles.obdblackbox.data.SourceStatus
import io.github.eliasmeireles.obdblackbox.data.VehicleDataSource
import io.github.eliasmeireles.obdblackbox.data.bridge.DiagnosticResult
import io.github.eliasmeireles.obdblackbox.data.bridge.DiagnosticsReader
import io.github.eliasmeireles.obdblackbox.data.elm.ReceivedDiagnostic
import io.github.eliasmeireles.obdblackbox.data.recording.RecorderFactory
import io.github.eliasmeireles.obdblackbox.data.recording.SessionRecorder
import io.github.eliasmeireles.obdblackbox.data.recording.TelemetryRow
import io.github.eliasmeireles.obdblackbox.domain.Signal
import io.github.eliasmeireles.obdblackbox.domain.VehicleSnapshot
import io.github.eliasmeireles.obdblackbox.domain.snapshot
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runTest
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class EventDiagnosticsTest : ResourceTest() {
    /** The car: each reading takes [readingMs]; while not [answering] nothing is read. */
    private class Car(private val now: () -> Long) : VehicleDataSource, DiagnosticsReader {
        val samples = Channel<VehicleSnapshot>(Channel.UNLIMITED)
        val requestedAt = mutableListOf<Long>()
        var answering = true
        var readingMs = 0L
        var cancelled = false
        lateinit var session: MonitorSession

        override val kind = SourceKind.OBD
        override val status = MutableStateFlow<SourceStatus>(SourceStatus.Connecting)
        override val diagnostics = MutableStateFlow<ReceivedDiagnostic?>(null)
        override fun snapshots(): Flow<VehicleSnapshot> = samples.receiveAsFlow()
        override suspend fun clearDtcs() = error("not used")

        override suspend fun requestDiagnostics(reason: String?): DiagnosticResult {
            requestedAt += now()
            if (!answering) return DiagnosticResult(false, "")
            val t = now()
            try { delay(readingMs) } catch (e: Exception) { cancelled = true; throw e }
            return DiagnosticResult(runCatching { read(reason!!, t) }.isSuccess, "")
        }

        fun read(reason: String, t: Long = now()) = session.recordDiagnostic("{\"t\":$t,\"reason\":\"$reason\",\"future\":1}")
    }

    private class Recorder : SessionRecorder {
        val stored = mutableListOf<JSONObject>()
        var full = false
        override val name = "memory.csv"
        override fun record(row: TelemetryRow) = Unit
        override fun recordDiagnostic(json: String) { check(!full); stored += JSONObject(json) }
        override fun close() = Unit
    }

    private class Trip(val scope: TestScope, val car: Car, val recorder: Recorder) {
        private fun now() = START + scope.testScheduler.currentTime

        fun sample(rpm: Double, throttle: Double = 16.0) {
            car.samples.trySend(snapshot(Signal.RPM to rpm, Signal.THROTTLE to throttle, at = now()))
            pass(1)
        }

        fun stall() { sample(800.0); pass(500); sample(500.0); pass(500); sample(0.0) }
        fun mark() { sample(800.0); car.session.markEvent(); sample(800.0) }
        fun pass(ms: Long) = scope.advanceTimeBy(ms)
        fun seconds() = car.requestedAt.map { (it - START) / 1_000 }
        fun labels(index: Int) = recorder.stored[index].optJSONArray("events").labels()
        private fun JSONArray?.labels() = List(this?.length() ?: 0) { this!!.getJSONObject(it).getString("label") }
    }

    private fun trip(test: Trip.() -> Unit) = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val now = { START + testScheduler.currentTime }
        val car = Car(now)
        val recorder = Recorder()
        car.session = MonitorSession(car, RecorderFactory { recorder }, TestScope(dispatcher), ioDispatcher = dispatcher, clock = now)
        car.session.start()
        Trip(this, car, recorder).test()
        car.session.stop()
    }

    @Test fun `a stall is followed by one reading, ten seconds later, linked to it`() = trip {
        stall()
        pass(9_990)
        assertEquals(emptyList<Long>(), seconds())
        pass(60_000)
        assertEquals(listOf(11L), seconds())
        assertEquals("event", recorder.stored.single().getString("reason"))
        assertEquals(1, recorder.stored.single().getInt("future"))
        val event = recorder.stored.single().getJSONArray("events").getJSONObject(0)
        assertEquals("desligou_sozinho_1", event.getString("label"))
        assertEquals(true, event.getBoolean("automatic"))
        assertEquals(START + 1_002, event.getLong("t"))
    }

    @Test fun `a manual mark is followed by a reading`() = trip {
        mark()
        pass(60_000)
        assertEquals(listOf("marca_1"), labels(0))
        assertEquals(1, recorder.stored.size)
    }

    @Test fun `switching off with the key asks for nothing`() = trip {
        sample(800.0); pass(600); sample(800.0); pass(600); sample(800.0, throttle = 11.0); pass(450); sample(0.0, throttle = 17.0)
        assertEquals("desligado_pela_chave_1", car.session.state.value.lastEvent?.label)
        pass(60_000)
        assertEquals(emptyList<Long>(), seconds())
    }

    @Test fun `events in a row share one reading, ten seconds after the last one`() = trip {
        mark(); pass(6_000); mark(); pass(6_000); mark()
        pass(60_000)
        assertEquals(listOf(22L), seconds())
        assertEquals(listOf("marca_1", "marca_2", "marca_3"), labels(0))
    }

    @Test fun `an event during a reading waits for its own and does not cancel it`() = trip {
        car.readingMs = 6_000
        mark(); pass(12_000); mark()
        pass(60_000)
        assertFalse(car.cancelled)
        assertEquals(listOf(listOf("marca_1"), listOf("marca_2")), recorder.stored.indices.map(::labels))
    }

    @Test fun `a silent ECU gets three requests and the next reading of the trip takes the event`() = trip {
        car.answering = false
        stall()
        pass(120_000)
        assertEquals(listOf(11L, 21L, 31L), seconds())
        car.read("connect")
        assertEquals("connect", recorder.stored.single().getString("reason"))
        assertEquals(listOf("desligou_sozinho_1"), labels(0))
        car.read("manual")
        assertFalse(recorder.stored[1].has("events"))
    }

    @Test fun `a manual reading made first counts and no other is taken`() = trip {
        mark(); pass(3_000)
        car.read("manual")
        pass(60_000)
        assertEquals(emptyList<Long>(), seconds())
        assertEquals(listOf("marca_1"), labels(0))
    }

    @Test fun `a reading that could not be stored is tried again with the event`() = trip {
        recorder.full = true
        mark(); pass(11_000)
        recorder.full = false
        pass(60_000)
        assertEquals(2, seconds().size)
        assertEquals(listOf("marca_1"), labels(0))
    }

    @Test fun `the next trip does not get the event of the previous one`() = trip {
        car.answering = false
        stall()
        pass(6 * 60_000)
        car.read("connect")
        assertFalse(recorder.stored.single().has("events"))
    }

    private companion object {
        const val START = 1_000_000L
    }
}
