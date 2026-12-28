package io.github.eliasmeireles.obdblackbox.session

import io.github.eliasmeireles.obdblackbox.ResourceTest
import io.github.eliasmeireles.obdblackbox.data.SourceKind
import io.github.eliasmeireles.obdblackbox.data.SourceStatus
import io.github.eliasmeireles.obdblackbox.data.VehicleDataSource
import io.github.eliasmeireles.obdblackbox.data.recording.CompositeRecorder
import io.github.eliasmeireles.obdblackbox.data.recording.CsvRecorder
import io.github.eliasmeireles.obdblackbox.data.recording.DiagnosticFile
import io.github.eliasmeireles.obdblackbox.data.recording.RecorderFactory
import io.github.eliasmeireles.obdblackbox.data.recording.RecordingProblem
import io.github.eliasmeireles.obdblackbox.data.recording.SessionInfo
import io.github.eliasmeireles.obdblackbox.data.upload.QueueRecorder
import io.github.eliasmeireles.obdblackbox.data.upload.QueuedLog
import io.github.eliasmeireles.obdblackbox.data.upload.QueuedSample
import io.github.eliasmeireles.obdblackbox.data.upload.UploadQueue
import io.github.eliasmeireles.obdblackbox.domain.Signal
import io.github.eliasmeireles.obdblackbox.domain.VehicleSnapshot
import io.github.eliasmeireles.obdblackbox.domain.events.RecordedEvent
import io.github.eliasmeireles.obdblackbox.domain.snapshot
import java.io.File
import java.nio.file.Files
import java.nio.file.Path
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** A CSV that is a link to /dev/full gets the real "no space left" error; removing the link frees the space. */
@OptIn(ExperimentalCoroutinesApi::class)
class RecordingFailureTest : ResourceTest() {
    @get:Rule val folder = TemporaryFolder()

    private class Source : VehicleDataSource {
        val channel = Channel<VehicleSnapshot>(Channel.UNLIMITED)
        override val kind = SourceKind.OBD
        override val status = MutableStateFlow<SourceStatus>(SourceStatus.Connected("1.0", simulatedCar = false))
        override fun snapshots() = channel.receiveAsFlow()
    }

    private class Queue(var full: Boolean = false) : UploadQueue {
        val sessions = mutableListOf<String>()
        val samples = mutableListOf<String>()
        private fun store(action: () -> Unit) = if (full) error("database or disk is full (code 13 SQLITE_FULL)") else action()
        override fun addSession(info: SessionInfo) = store { sessions += info.id }
        override fun enqueue(sessionId: String, timestampMs: Long, json: String) = store { samples += json }
        override fun unregisteredSessions() = emptyList<SessionInfo>()
        override fun markRegistered(sessionId: String) = Unit
        override fun markUnregistered(sessionId: String) = Unit
        override fun nextBatch(limit: Int) = emptyList<QueuedSample>()
        override fun remove(ids: List<Long>) = Unit
        override fun pendingCount() = 0L
        override fun enqueueLog(json: String) = Unit
        override fun nextLogs(limit: Int) = emptyList<QueuedLog>()
        override fun removeLogs(ids: List<Long>) = Unit
    }

    private inner class Trip(scope: TestScope, csvFull: Boolean, val queue: Queue = Queue()) {
        private val scheduler = scope.testScheduler
        private val dispatcher = StandardTestDispatcher(scheduler)
        private val source = Source()
        private var now = 0L
        private var files = 0
        private var sent = 0
        val logged = mutableListOf<String>()
        val events = mutableListOf<RecordedEvent>()
        val session = MonitorSession(source, CompositeRecorder.factory(RecorderFactory {
            val file = csv(files++)
            if (csvFull) Files.createSymbolicLink(file.toPath(), Path.of("/dev/full"))
            CsvRecorder(file.name, file, DiagnosticFile(File(folder.root, "unused")))
        }, QueueRecorder.factory(queue)), scope, ioDispatcher = dispatcher, clock = { now }, onEvent = { events += it },
            log = { _, tag, message -> logged += "$tag: $message" })

        val problem get() = session.state.value.recordingProblem

        init { session.start() }

        fun read(count: Int) = repeat(count) {
            now += 250
            source.channel.trySend(snapshot(Signal.RPM to 800.0 + sent++, at = now))
            scheduler.advanceUntilIdle()
        }

        fun pause(ms: Long) { now += ms }
    }

    private fun csv(index: Int) = File(folder.root, "trip$index.csv")

    /** RPM of every row, which also proves that no line is broken or repeated. */
    private fun rpms(file: File): List<Int> {
        val lines = file.readLines()
        val columns = lines.first().split(",")
        return lines.drop(1).map { it.split(",").also { cells -> assertEquals(columns.size, cells.size) }[columns.indexOf("rpm")].toDouble().toInt() }
    }

    @Test fun `a full phone keeps the dashboard events and upload and records everything once there is space`() = runTest {
        val trip = Trip(this, csvFull = true)
        trip.read(60)
        trip.session.markEvent()
        trip.read(1)
        assertEquals(RecordingProblem.NO_SPACE, trip.problem)
        assertEquals(860.0, trip.session.state.value.snapshot!![Signal.RPM])
        assertEquals(listOf("marca_1"), trip.events.map { it.label })
        assertEquals(61, trip.queue.samples.size)

        Files.delete(csv(0).toPath())
        trip.read(25)
        assertNull(trip.problem)
        trip.session.stop()
        advanceUntilIdle()
        assertEquals((800..885).toList(), rpms(csv(0)))
        assertEquals(listOf("recording: recording failed: NO_SPACE (IOException)", "recording: recording again"), trip.logged)
    }

    @Test fun `a full upload queue keeps the csv and registers the session later`() = runTest {
        val trip = Trip(this, csvFull = false, queue = Queue(full = true))
        trip.read(30)
        assertEquals(RecordingProblem.NO_SPACE, trip.problem)
        assertEquals(emptyList<String>(), trip.queue.sessions)
        trip.queue.full = false
        trip.read(2)
        assertNull(trip.problem)
        assertEquals(1, trip.queue.sessions.size)
        assertEquals(2, trip.queue.samples.size)
        trip.session.stop()
        advanceUntilIdle()
        assertEquals((800..831).toList(), rpms(csv(0)))
    }

    @Test fun `changing trips and stopping with a full phone do not break the monitoring`() = runTest {
        val trip = Trip(this, csvFull = true)
        trip.read(3)
        trip.pause(6 * 60_000)
        trip.read(3)
        assertEquals("trip1.csv", trip.session.state.value.recordingName)
        assertEquals(805.0, trip.session.state.value.snapshot!![Signal.RPM])
        trip.session.stop()
        advanceUntilIdle()
        // Same scope: an exception that escaped the reading would fail this test.
        assertEquals(RecordingProblem.NO_SPACE, trip.problem)
        assertEquals(1, trip.logged.size)
    }
}
