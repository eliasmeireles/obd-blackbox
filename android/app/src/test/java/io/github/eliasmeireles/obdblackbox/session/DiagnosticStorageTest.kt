package io.github.eliasmeireles.obdblackbox.session

import io.github.eliasmeireles.obdblackbox.ResourceTest
import io.github.eliasmeireles.obdblackbox.data.SourceStatus
import io.github.eliasmeireles.obdblackbox.data.bridge.BridgeConnection
import io.github.eliasmeireles.obdblackbox.data.bridge.BridgeSource
import io.github.eliasmeireles.obdblackbox.data.elm.ElmBridge
import io.github.eliasmeireles.obdblackbox.data.elm.FakeElm
import io.github.eliasmeireles.obdblackbox.data.elm.ReceivedDiagnostic
import io.github.eliasmeireles.obdblackbox.data.logs.AppLog
import io.github.eliasmeireles.obdblackbox.data.recording.FileRecorderFactory
import java.io.File
import java.io.IOException
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.LinkedBlockingQueue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** From the adapter to the file on the phone, wired as in the app without a server. */
class DiagnosticStorageTest : ResourceTest() {
    @get:Rule val folder = TemporaryFolder()

    private val vin = "EXAMPLEVIN00000001"
    private val logged = CopyOnWriteArrayList<String>()
    private val log = AppLog { _, _, message -> logged += message }

    private fun diagnosticFiles() = folder.root.listFiles()!!.filter { it.name.endsWith(".diagnostics.jsonl") }

    private fun reasons(file: File) = file.readLines().map { ReceivedDiagnostic.parse(it).snapshot.reason }

    private fun withSource(
        connect: () -> BridgeConnection,
        save: (MonitorSession, String) -> Unit = { session, json -> session.recordDiagnostic(json) },
        test: suspend (BridgeSource) -> Unit,
    ) = runBlocking {
        val job = Job()
        lateinit var session: MonitorSession
        val source = BridgeSource({ connect() }, saveDiagnostic = { save(session, it.json) }, log = log)
        session = MonitorSession(source, FileRecorderFactory(folder.root), CoroutineScope(job + Dispatchers.IO))
        session.start()
        try {
            withTimeout(15_000) { test(source) }
        } finally {
            session.stop()
            job.cancelAndJoin()
        }
    }

    @Test fun `every reading is kept next to the csv after the session ends`() {
        val fake = FakeElm(vehicleInfo = mapOf(2 to vin))
        var savedBeforeErasing = false
        withSource(
            connect = { ElmBridge(fake).start() },
            save = { session, json ->
                session.recordDiagnostic(json)
                if ("before_clear" in json) savedBeforeErasing = "04" !in fake.received && "before_clear" in reasons(diagnosticFiles().single())
            },
        ) { source ->
            source.diagnostics.first { it != null }
            assertTrue(source.requestDiagnostics().ok)
            assertTrue(source.clearDtcs().ok)
        }
        val file = diagnosticFiles().single()
        assertEquals(listOf("connect", "manual", "before_clear", "after_clear"), reasons(file))
        assertEquals(vin, ReceivedDiagnostic.parse(file.readLines().first()).snapshot.vin)
        assertTrue(File(folder.root, file.name.replace(".diagnostics.jsonl", ".csv")).exists())
        assertTrue(savedBeforeErasing)
        assertTrue(logged.isNotEmpty() && logged.none { vin in it })
    }

    @Test fun `a full phone blocks clearing but keeps the car connected`() {
        val fake = FakeElm(vehicleInfo = mapOf(2 to vin))
        var connections = 0
        withSource(connect = { connections++; ElmBridge(fake).start() }, save = { _, json -> throw IOException("no space for $json") }) { source ->
            source.diagnostics.first { it != null }
            assertEquals("não foi possível guardar o diagnóstico", source.requestDiagnostics().message)
            assertEquals("não foi possível guardar o diagnóstico antes de apagar", source.clearDtcs().message)
            assertTrue(source.status.value is SourceStatus.Connected)
        }
        assertFalse("04" in fake.received)
        assertEquals(1, connections)
        assertTrue(logged.any { "could not be saved" in it } && logged.none { vin in it })
    }

    @Test fun `codes cleared without a stored after reading are not reported as a full success`() {
        withSource(
            connect = { ElmBridge(FakeElm()).start() },
            save = { session, json -> if ("after_clear" in json) throw IOException("full") else session.recordDiagnostic(json) },
        ) { source ->
            source.diagnostics.first { it != null }
            assertEquals("códigos apagados, mas não foi possível guardar a leitura feita depois", source.clearDtcs().message)
        }
    }

    @Test fun `a trip that could not open its files is retried on the next reading`() {
        var now = 0L
        var full = false
        val files = FileRecorderFactory(folder.root)
        val session = MonitorSession(
            BridgeSource({ throw IOException("unused") }),
            { if (full) throw IOException("full") else files.create(it) },
            CoroutineScope(Job()),
            clock = { now },
        )
        session.recordDiagnostic("1")
        now += 3_600_000
        full = true
        assertThrows(IOException::class.java) { session.recordDiagnostic("2") }
        full = false
        session.recordDiagnostic("3")
        assertEquals(setOf("1\n", "3\n"), diagnosticFiles().map { it.readText() }.toSet())
    }

    /** Answers DIAG and DTC CLEAR by itself, as an external bridge over TCP does. */
    private class ExternalBridge : BridgeConnection {
        private val lines = LinkedBlockingQueue(listOf("HELLO tmb/1 fw=x mode=can"))
        val sent = CopyOnWriteArrayList<String>()
        override fun readLine(): String? = lines.take().takeIf { it != "END" }
        override fun send(line: String) {
            sent += line
            if (line == "DIAG") lines += listOf("""DIAG {"t":1,"reason":"manual"}""", "OK DIAG")
            if (line == "DTC CLEAR") lines += "OK DTC CLEAR"
        }
        override fun close() { lines += "END" }
    }

    @Test fun `an external bridge is only asked to clear after the app stored a reading`() {
        val bridge = ExternalBridge()
        withSource(connect = { bridge }) { source ->
            source.status.first { it is SourceStatus.Connected }
            assertTrue(source.clearDtcs().ok)
        }
        assertEquals(listOf("DIAG", "DTC CLEAR"), bridge.sent.filter { it.startsWith("D") })
        assertEquals(listOf("manual"), reasons(diagnosticFiles().single()))
    }

    @Test fun `an external bridge is not asked to clear when the reading was not stored`() {
        val bridge = ExternalBridge()
        withSource(connect = { bridge }, save = { _, _ -> throw IOException("full") }) { source ->
            source.status.first { it is SourceStatus.Connected }
            assertFalse(source.clearDtcs().ok)
        }
        assertFalse("DTC CLEAR" in bridge.sent)
    }
}
