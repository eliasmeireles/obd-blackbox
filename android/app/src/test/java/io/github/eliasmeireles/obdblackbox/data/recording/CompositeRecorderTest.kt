package io.github.eliasmeireles.obdblackbox.data.recording

import io.github.eliasmeireles.obdblackbox.data.SourceKind
import io.github.eliasmeireles.obdblackbox.domain.snapshot
import java.io.IOException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class CompositeRecorderTest : io.github.eliasmeireles.obdblackbox.ResourceTest() {
    private class Memory(override val name: String) : SessionRecorder {
        val rows = mutableListOf<TelemetryRow>()
        var closed = false
        override fun record(row: TelemetryRow) { rows += row }
        val diagnostics = mutableListOf<String>()
        override fun recordDiagnostic(json: String) { diagnostics += json }
        override fun close() { closed = true }
    }

    @Test fun `forwards rows and closes every recorder`() {
        val a = Memory("a.csv")
        val b = Memory("fila")
        val recorder = CompositeRecorder.factory(RecorderFactory { a }, RecorderFactory { b })
            .create(SessionInfo("s1", SourceKind.SIMULATION, 0L))
        recorder.use { it.record(TelemetryRow(snapshot(), null, emptyList(), null)) }
        assertEquals("a.csv", recorder.name)
        assertEquals(1, a.rows.size)
        assertEquals(1, b.rows.size)
        assertTrue(a.closed && b.closed)
    }

    @Test fun `a full phone is reported but the diagnostic still reaches the upload queue`() {
        val full = object : SessionRecorder {
            override val name = "a.csv"
            override fun record(row: TelemetryRow) = Unit
            override fun recordDiagnostic(json: String) = throw IOException("no space left")
            override fun close() = Unit
        }
        val queue = Memory("fila")
        assertThrows(IOException::class.java) { CompositeRecorder(listOf(full, queue)).recordDiagnostic("{}") }
        assertEquals(listOf("{}"), queue.diagnostics)
    }
}
