package io.github.eliasmeireles.obdblackbox.session

import io.github.eliasmeireles.obdblackbox.data.SourceKind
import io.github.eliasmeireles.obdblackbox.data.SourceStatus
import io.github.eliasmeireles.obdblackbox.data.VehicleDataSource
import io.github.eliasmeireles.obdblackbox.data.recording.FileRecorderFactory
import io.github.eliasmeireles.obdblackbox.data.recording.RecorderFactory
import io.github.eliasmeireles.obdblackbox.data.recording.SessionRecorder
import io.github.eliasmeireles.obdblackbox.data.recording.TelemetryRow
import io.github.eliasmeireles.obdblackbox.domain.Signal
import io.github.eliasmeireles.obdblackbox.domain.VehicleSnapshot
import io.github.eliasmeireles.obdblackbox.domain.alerts.AlertId
import io.github.eliasmeireles.obdblackbox.domain.events.RecordedEvent
import io.github.eliasmeireles.obdblackbox.domain.snapshot
import io.github.eliasmeireles.obdblackbox.domain.fuel.FuelAdjustment
import io.github.eliasmeireles.obdblackbox.domain.fuel.FuelAdjustmentStore
import io.github.eliasmeireles.obdblackbox.domain.fuel.FuelBasis
import io.github.eliasmeireles.obdblackbox.domain.fuel.FuelHistoryStore
import io.github.eliasmeireles.obdblackbox.domain.fuel.FuelUsage
import io.github.eliasmeireles.obdblackbox.domain.fuel.TankFuel
import io.github.eliasmeireles.obdblackbox.domain.fuel.TankUsage
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class MonitorSessionTest : io.github.eliasmeireles.obdblackbox.ResourceTest() {
    @Test fun `stop flushes the latest learned sample before another session loads it`() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        var saved = emptyList<FuelUsage>()
        var saves = 0
        val store = object : FuelHistoryStore {
            override fun load() = saved
            override fun save(usage: List<FuelUsage>) { saved = usage; saves++ }
        }
        val source = FakeSource(SourceKind.OBD)
        val session = MonitorSession(source, RecorderFactory { MemoryRecorder() }, TestScope(dispatcher),
            ioDispatcher = dispatcher, fuelHistoryStore = store)
        session.start()
        for (at in listOf(0L, 1000L, 2000L)) {
            source.channel.send(snapshot(Signal.RPM to 2000.0, Signal.MAP to 50.0, Signal.SPEED to 60.0, at = at))
        }
        advanceUntilIdle()
        assertEquals(60.0 / 3600.0, saved.sumOf { it.distanceKm }, 0.0001)
        session.stop()
        assertEquals(120.0 / 3600.0, saved.sumOf { it.distanceKm }, 0.0001)
        assertEquals(2, saves)
        advanceUntilIdle()
        assertEquals(2, saves)
    }

    @Test fun `a refill works without the car and never touches the simulation`() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val history = object : FuelHistoryStore {
            override fun load() = listOf(FuelUsage(100.0, 8.0))
            override fun save(usage: List<FuelUsage>) = Unit
        }
        val adjustment = object : FuelAdjustmentStore {
            override fun load() = FuelAdjustment(sinceFull = TankUsage(400.0, 40.0))
            override fun save(adjustment: FuelAdjustment) = Unit
        }
        fun session(source: FakeSource) = MonitorSession(source, RecorderFactory { MemoryRecorder() }, TestScope(dispatcher),
            ioDispatcher = dispatcher, fuelHistoryStore = history, fuelAdjustmentStore = adjustment)

        val real = session(FakeSource(SourceKind.OBD))
        real.refill(50.0, true, TankFuel.GASOLINE)
        assertEquals(1.25, real.state.value.fuelAdjustment.factor, 0.0)
        assertEquals(FuelBasis.ADJUSTED, real.state.value.fuelBasis)
        assertEquals(10.0, real.state.value.fuelRange.averageKmPerLiter!!, 1e-9)

        val source = FakeSource(SourceKind.SIMULATION)
        val simulated = session(source)
        simulated.refill(50.0, true, TankFuel.GASOLINE)
        simulated.start()
        for (at in 0L..60_000L step 1_000L) {
            source.channel.send(snapshot(Signal.RPM to 2000.0, Signal.MAP to 50.0, Signal.SPEED to 60.0, at = at))
        }
        advanceUntilIdle()
        assertEquals(FuelBasis.ESTIMATED, simulated.state.value.fuelBasis)
        assertEquals(1.25, simulated.state.value.fuelAdjustment.factor, 0.0)
        assertEquals("simulated driving is not counted", TankUsage(), simulated.state.value.fuelAdjustment.sinceFull)
        simulated.stop()
    }

    @Test fun `every reading reports its alerts and whether the data is simulated`() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val reported = mutableListOf<Pair<List<AlertId>, SourceKind>>()
        for (kind in listOf(SourceKind.OBD, SourceKind.SIMULATION)) {
            val source = FakeSource(kind)
            val session = MonitorSession(source, RecorderFactory { MemoryRecorder() }, TestScope(dispatcher), ioDispatcher = dispatcher,
                onAlerts = { alerts, from -> reported += alerts.map { it.id } to from })
            session.start()
            source.channel.send(snapshot(Signal.COOLANT_TEMP to 110.0))
            source.channel.send(snapshot(Signal.COOLANT_TEMP to 90.0))
            advanceUntilIdle()
            session.stop()
        }
        val hot = listOf(AlertId.OVERHEAT)
        assertEquals(
            listOf(hot to SourceKind.OBD, emptyList<AlertId>() to SourceKind.OBD, hot to SourceKind.SIMULATION, emptyList<AlertId>() to SourceKind.SIMULATION),
            reported,
        )
    }

    @Test fun `key off is recorded automatically without a stall alert`() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val source = FakeSource()
        val recorder = MemoryRecorder()
        val events = mutableListOf<RecordedEvent>()
        val session = MonitorSession(source, RecorderFactory { recorder }, TestScope(dispatcher), ioDispatcher = dispatcher, onEvent = { events += it })
        session.start()
        listOf(
            Triple(892.0, 13.62, 16.1), Triple(901.0, 13.62, 16.1),
            Triple(918.0, 12.62, 11.0), Triple(0.0, 12.62, 17.3),
        ).zip(listOf(0L, 600L, 1200L, 1650L)).forEach { (values, at) ->
            source.channel.send(snapshot(Signal.RPM to values.first, Signal.MODULE_VOLTAGE to values.second,
                Signal.THROTTLE to values.third, at = at))
        }
        advanceUntilIdle()
        assertEquals("desligado_pela_chave_1", recorder.rows.last().event?.label)
        assertEquals(true, recorder.rows.last().event?.automatic)
        assertEquals(emptyList<Any>(), recorder.rows.last().alerts)
        assertEquals(listOf(recorder.rows.last().event), events)
        session.stop()
    }

    @Test fun `real samples use persisted range while simulation never learns from real history`() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val store = object : FuelHistoryStore {
            override fun load() = listOf(FuelUsage(20.0, 2.0))
            override fun save(usage: List<FuelUsage>) = Unit
        }
        for ((kind, expected) in listOf(SourceKind.OBD to 250.0, SourceKind.SIMULATION to null)) {
            val source = FakeSource(kind)
            val recorder = MemoryRecorder()
            val session = MonitorSession(source, RecorderFactory { recorder }, TestScope(dispatcher),
                ioDispatcher = dispatcher, fuelHistoryStore = store)
            session.start()
            source.channel.send(snapshot(Signal.FUEL_LEVEL to 50.0, Signal.RPM to 850.0, at = 0))
            source.channel.send(snapshot(at = 1000))
            advanceUntilIdle()
            assertEquals(expected, session.state.value.fuelRange.rangeKm)
            recorder.rows.forEach {
                assertEquals(25.0, it.fuelLitersEst!!, 0.001)
                assertEquals(expected, it.fuelRangeKmEst)
            }
            session.stop()
        }
    }

    @Test fun `a mark with no readings flowing protects the video at once`() = runTest {
        val events = mutableListOf<RecordedEvent>()
        val session = MonitorSession(FakeSource(SourceKind.OBD), RecorderFactory { MemoryRecorder() }, TestScope(StandardTestDispatcher(testScheduler)),
            clock = { 10_000L }, onEvent = { events += it })
        session.markEvent()
        assertEquals(listOf(RecordedEvent("marca_1", 10_000L, automatic = false)), events)
        assertEquals(1, session.state.value.eventCount)
    }

    @Test fun `the remembered average shows before the first reading`() = runTest {
        val store = object : FuelHistoryStore {
            override fun load() = listOf(FuelUsage(4.55, 1.126))
            override fun save(usage: List<FuelUsage>) = Unit
        }
        val session = MonitorSession(FakeSource(SourceKind.OBD), RecorderFactory { MemoryRecorder() }, TestScope(StandardTestDispatcher(testScheduler)),
            fuelHistoryStore = store)
        assertEquals(4.55 / 1.126, session.state.value.fuelRange.averageKmPerLiter!!, 0.001)
    }

    private class FakeSource(override val kind: SourceKind = SourceKind.SIMULATION) : VehicleDataSource {
        val channel = Channel<VehicleSnapshot>(Channel.UNLIMITED)
        override val status = MutableStateFlow<SourceStatus>(SourceStatus.Simulated)
        override fun snapshots(): Flow<VehicleSnapshot> = channel.receiveAsFlow()
    }

    private class MemoryRecorder : SessionRecorder {
        val rows = mutableListOf<TelemetryRow>()
        override val name = "memory.csv"
        var closed = false
        override fun record(row: TelemetryRow) { rows += row }
        override fun recordDiagnostic(json: String) = Unit
        override fun close() { closed = true }
    }

    private fun running(at: Long) = snapshot(Signal.RPM to 800.0, Signal.SPEED to 0.0, Signal.MAP to 32.0, at = at)
    private fun dead(at: Long) = snapshot(Signal.RPM to 0.0, Signal.SPEED to 0.0, Signal.MAP to 96.0, at = at)

    @Test fun `records samples, manual marks and automatic stall events`() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val source = FakeSource()
        val recorder = MemoryRecorder()
        val events = mutableListOf<RecordedEvent>()
        val session = MonitorSession(source, RecorderFactory { recorder }, TestScope(dispatcher), ioDispatcher = dispatcher, onEvent = { events += it })

        session.start()
        source.channel.send(running(0))
        advanceUntilIdle()
        session.markEvent()
        source.channel.send(running(200))
        source.channel.send(dead(400))
        advanceUntilIdle()

        assertEquals(listOf(null, "marca_1", "desligou_sozinho_2"), recorder.rows.map { it.event?.label })
        assertEquals(recorder.rows.mapNotNull { it.event }, events)
        val state = session.state.value
        assertEquals(2, state.eventCount)
        assertEquals("memory.csv", state.recordingName)
        assertEquals(true, state.lastEvent?.automatic)
        session.stop()
    }

    @Test fun `engine found stopped after losing the adapter records no event`() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val source = FakeSource()
        val recorder = MemoryRecorder()
        val events = mutableListOf<RecordedEvent>()
        val session = MonitorSession(source, RecorderFactory { recorder }, TestScope(dispatcher), ioDispatcher = dispatcher, onEvent = { events += it })

        session.start()
        source.channel.send(running(0))
        source.channel.send(dead(600_000))
        advanceUntilIdle()

        assertEquals(listOf(null, null), recorder.rows.map { it.event })
        assertEquals(emptyList<RecordedEvent>(), events)
        session.stop()
    }

    @Test fun `profile reaches the recording identity fuel estimate and tank calculation`() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val profile = io.github.eliasmeireles.obdblackbox.domain.vehicle.VehicleProfile("Example car", 80.0, 3.2)
        val source = FakeSource()
        val sample = snapshot(Signal.RPM to 800.0, Signal.MAP to 32.0, Signal.FUEL_LEVEL to 50.0)
        val session = MonitorSession(source, RecorderFactory { MemoryRecorder() }, TestScope(dispatcher),
            vehicle = profile, ioDispatcher = dispatcher)
        session.start()
        source.channel.send(sample)
        advanceUntilIdle()
        assertEquals("Example car", session.recordingSession().vehicle)
        assertEquals(profile.fuelEstimator().litersPerHour(sample), session.state.value.fuelRateLph)
        assertEquals(40.0, session.state.value.fuelRange.litersLeft!!, 0.0)
        session.stop()
    }

    @Test fun `state starts empty`() {
        val session = MonitorSession(FakeSource(), RecorderFactory { MemoryRecorder() }, TestScope())
        assertNull(session.state.value.snapshot)
    }

    @Test fun `nothing is recorded until the first sample arrives`() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        var created = 0
        val session = MonitorSession(FakeSource(), RecorderFactory { created++; MemoryRecorder() }, TestScope(dispatcher), ioDispatcher = dispatcher)
        session.start()
        advanceUntilIdle()
        assertEquals(0, created)
        assertNull(session.state.value.recordingName)
        session.stop()
    }

    @Test fun `a bridge that turns out to be simulated opens a separate simulation session`() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val source = FakeSource(SourceKind.OBD).apply { status.value = SourceStatus.Connected("1.0", simulatedCar = false) }
        val kinds = mutableListOf<SourceKind>()
        val session = MonitorSession(source, RecorderFactory { kinds += it.kind; MemoryRecorder() }, TestScope(dispatcher), ioDispatcher = dispatcher)
        session.start()
        source.channel.send(running(0))
        advanceUntilIdle()
        source.status.value = SourceStatus.Connected("fake", simulatedCar = true)
        source.channel.send(running(200))
        source.channel.send(running(400))
        advanceUntilIdle()
        assertEquals(listOf(SourceKind.OBD, SourceKind.SIMULATION), kinds)
        assertEquals(SourceKind.SIMULATION, session.state.value.sourceKind)
        session.stop()
    }

    @Test fun `a diagnostic before samples opens the same recording session used by later samples`() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val source = FakeSource()
        val created = mutableListOf<String>()
        val recorder = MemoryRecorder()
        val session = MonitorSession(source, RecorderFactory { created += it.id; recorder }, TestScope(dispatcher), ioDispatcher = dispatcher)
        session.start()
        val diagnosticSession = session.recordingSession()
        source.channel.send(running(200))
        advanceUntilIdle()
        assertEquals(listOf(diagnosticSession.id), created)
        assertEquals(diagnosticSession.id, session.recordingSession().id)
        assertEquals(1, recorder.rows.size)
        session.stop()
    }

    /** One car over several days: the source never completes, only the readings pause. */
    private class Trips(scope: TestScope, val source: FakeSource = FakeSource(SourceKind.OBD), store: FuelHistoryStore = FuelHistoryStore.NONE,
        factory: RecorderFactory? = null) {
        val scheduler = scope.testScheduler
        val dispatcher = StandardTestDispatcher(scheduler)
        var now = 0L
        val sessions = mutableListOf<String>()
        val recorders = mutableListOf<MemoryRecorder>()
        val session = MonitorSession(source, factory ?: RecorderFactory { sessions += it.id; MemoryRecorder().also(recorders::add) },
            TestScope(dispatcher), ioDispatcher = dispatcher, clock = { now }, fuelHistoryStore = store)

        fun read(at: Long, vararg values: Pair<Signal, Double>) {
            now = at
            source.channel.trySend(snapshot(*values, at = at))
            scheduler.advanceUntilIdle()
        }

        fun drive(from: Long, speed: Double = 60.0) = (0..10).forEach {
            read(from + it * 1000L, Signal.RPM to 2000.0, Signal.MAP to 50.0, Signal.SPEED to speed, Signal.FUEL_LEVEL to 50.0)
        }
    }

    @Test fun `a long pause starts another recording with its own totals`() = runTest {
        val trips = Trips(this)
        trips.session.start()
        trips.drive(0, speed = 100.0)
        trips.session.markEvent()
        trips.read(11_000, Signal.RPM to 2000.0, Signal.SPEED to 100.0)
        trips.drive(32 * MINUTE)

        assertEquals(2, trips.sessions.distinct().size)
        assertEquals(listOf(12, 11), trips.recorders.map { it.rows.size })
        assertEquals(listOf(true, false), trips.recorders.map { it.closed })
        val state = trips.session.state.value
        assertEquals(60.0, state.trip.maxSpeedKmh, 0.0)
        assertEquals(60.0 * 10 / 3600, state.trip.distanceKm, 1e-6)
        assertEquals(10_000L, state.trip.elapsedMs)
        assertEquals(0, state.eventCount)
        trips.session.stop()
    }

    @Test fun `each trip has its own CSV file`() = runTest {
        val directory = java.nio.file.Files.createTempDirectory("trips").toFile()
        try {
            val trips = Trips(this, factory = FileRecorderFactory(directory))
            trips.session.start()
            trips.drive(0)
            trips.drive(32 * MINUTE)
            trips.session.stop()
            advanceUntilIdle()
            val firstReadings = directory.listFiles()!!.map { it.readLines() }.onEach { assertEquals(12, it.size) }
                .map { it[1].split(',')[1].toLong() }
            assertEquals(listOf(0L, 32 * MINUTE), firstReadings.sorted())
        } finally {
            directory.deleteRecursively()
        }
    }

    @Test fun `a short drop stays in the same trip`() = runTest {
        val trips = Trips(this)
        trips.session.start()
        trips.drive(0)
        trips.drive(10_000 + 5 * MINUTE)
        assertEquals(1, trips.sessions.size)
        assertEquals(60.0 * 20 / 3600, trips.session.state.value.trip.distanceKm, 60.0 * 6 / 3600)
        trips.session.stop()
    }

    @Test fun `the diagnostic read on connection belongs to the trip that starts`() = runTest {
        val trips = Trips(this)
        trips.session.start()
        trips.drive(0)
        trips.now = 60 * MINUTE
        val diagnosticSession = trips.session.recordingSession()
        assertEquals(0.0, trips.session.state.value.trip.distanceKm, 0.0)
        trips.drive(60 * MINUTE + 2_000)
        assertEquals(2, trips.sessions.size)
        assertEquals(trips.sessions.last(), diagnosticSession.id)
        assertEquals(11, trips.recorders.last().rows.size)
        trips.session.stop()
    }

    @Test fun `the learned average and the range survive the change of trip`() = runTest {
        val trips = Trips(this, store = object : FuelHistoryStore {
            override fun load() = listOf(FuelUsage(20.0, 2.0))
            override fun save(usage: List<FuelUsage>) = Unit
        })
        trips.session.start()
        trips.drive(0)
        val before = trips.session.state.value.fuelRange
        trips.read(60 * MINUTE, Signal.RPM to 0.0)
        assertEquals(2, trips.sessions.size)
        assertEquals(before, trips.session.state.value.fuelRange)
        trips.session.stop()
    }

    @Test fun `a trip that starts with the engine off is not a stall of the previous one`() = runTest {
        val trips = Trips(this)
        trips.session.start()
        trips.drive(0)
        trips.read(60 * MINUTE, Signal.RPM to 0.0, Signal.SPEED to 0.0)
        assertEquals(listOf(null), trips.recorders.last().rows.takeLast(1).map { it.event })
        trips.session.stop()
    }

    @Test fun `stop closes the recording at once and ignores what arrives later`() = runTest {
        val trips = Trips(this)
        trips.session.start()
        trips.drive(0)
        val rows = trips.recorders.single().rows.size
        trips.session.stop()
        assertEquals(true, trips.recorders.single().closed)
        assertNull(trips.session.state.value.recordingName)
        trips.drive(2_000)
        assertEquals(rows, trips.recorders.single().rows.size)
        assertTrue(runCatching { trips.session.recordDiagnostic("{}") }.isFailure)
        assertEquals(1, trips.recorders.size)
    }

    @Test fun `samples the ECU did not answer do not keep the trip open`() = runTest {
        val trips = Trips(this)
        trips.session.start()
        trips.drive(0)
        (1L..10L).forEach { trips.read(it * MINUTE) }
        assertEquals(1, trips.sessions.size)
        trips.drive(11 * MINUTE)
        assertEquals(2, trips.sessions.size)
        trips.session.stop()
    }

    private companion object {
        const val MINUTE = 60_000L
    }
}
