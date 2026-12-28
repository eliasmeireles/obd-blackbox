package io.github.eliasmeireles.obdblackbox.data.trips

import io.github.eliasmeireles.obdblackbox.ResourceTest
import io.github.eliasmeireles.obdblackbox.data.SourceKind
import io.github.eliasmeireles.obdblackbox.data.recording.FileRecorderFactory
import io.github.eliasmeireles.obdblackbox.data.recording.SessionInfo
import io.github.eliasmeireles.obdblackbox.data.recording.TelemetryRow
import io.github.eliasmeireles.obdblackbox.domain.Signal
import io.github.eliasmeireles.obdblackbox.domain.snapshot
import java.io.File
import java.time.LocalDateTime
import java.time.ZoneOffset
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class TripFilesTest : ResourceTest() {
    @get:Rule val folder = TemporaryFolder()
    private val logs by lazy { folder.newFolder("logs") }
    private val shared by lazy { File(folder.root, "shared") }
    private val files by lazy { TripFiles(logs, shared, ZoneOffset.UTC) }
    private val all = TripShare(csv = true, diagnostics = true, includeVin = false)

    private fun record(vararg diagnostics: String): TripFile {
        val factory = FileRecorderFactory(logs) { LocalDateTime.of(2026, 11, 6, 17, 40, 5) }
        factory.create(SessionInfo("1234567890", SourceKind.OBD, 0, "Meu carro-2")).use { recorder ->
            recorder.record(TelemetryRow(snapshot(Signal.RPM to 900.0, at = 1_000), null, emptyList(), null))
            diagnostics.forEach(recorder::recordDiagnostic)
        }
        return files.list().single()
    }

    @Test fun `lists what the recorder writes and old names newest first`() {
        listOf("obd-sim-20261105-205500.csv", "elm-20261106.log", "obd-x-obd-20269999-205500-abc.csv", "notes.csv").forEach { File(logs, it).writeText("") }
        FileRecorderFactory(logs) { LocalDateTime.of(2026, 11, 6, 17, 40, 5) }.create(SessionInfo("1234567890", SourceKind.OBD, 0, "Meu carro-2")).close()
        val (new, old) = files.list().also { assertEquals(2, it.size) }
        assertEquals("Meu carro-2" to SourceKind.OBD, new.vehicle to new.kind)
        assertEquals(LocalDateTime.of(2026, 11, 6, 17, 40, 5).toInstant(ZoneOffset.UTC).toEpochMilli(), new.startedAtMs)
        assertEquals("" to SourceKind.SIMULATION, old.vehicle to old.kind)
        assertFalse(files.summary(old)!!.hasReadings)
    }

    @Test fun `no directory yet means no trips`() = assertTrue(TripFiles(File(folder.root, "missing"), shared).list().isEmpty())

    @Test fun `summary and diagnostics skip a cut reading`() {
        val trip = record(READING)
        trip.diagnostics.appendText("{\"t\":1,\"rea")
        assertEquals(listOf("connect"), files.diagnostics(trip).map { it.snapshot.reason })
        assertTrue(files.summary(trip)!!.hasReadings)
    }

    @Test fun `codes of the other ECUs count too`() {
        val trip = record("""{"t":1,"reason":"connect","dtcs":{"stored":["P0335"]},"other_ecus":[{"ecu_id":"7E9","dtcs":{"stored":["P0700","P0335"]}},{"ecu_id":"7EA"}]}""")
        assertEquals(listOf("P0335", "P0700"), files.diagnostics(trip).single().snapshot.allCodes)
    }

    @Test fun `shared diagnostics carry no VIN anywhere unless asked`() {
        val trip = record(READING, NESTED)
        trip.diagnostics.appendText("{\"vin\":\"$VIN\"")
        val export = files.export(trip, all)
        assertEquals(1, export.skippedReadings)
        assertEquals(trip.csv, export.files.first())
        assertEquals(shared, export.files.last().parentFile)
        export.files.forEach { assertFalse(it.name, it.readText().contains(VIN, ignoreCase = true)) }
        val clean = export.files.last().readLines()
        assertEquals(2, clean.size)
        assertTrue(clean.first().contains("P0335"))
        assertTrue(trip.diagnostics.readText().contains(VIN))

        assertEquals(listOf(trip.diagnostics), files.export(trip, TripShare(csv = false, diagnostics = true, includeVin = true)).files)
        assertEquals(listOf(trip.csv), files.export(trip, TripShare(csv = true, diagnostics = false, includeVin = false)).files)
    }

    @Test fun `nothing is handed over when no reading can be cleaned`() {
        val trip = record("not json")
        assertEquals(TripExport(emptyList(), 1), files.export(trip, all.copy(csv = false)))
    }

    @Test fun `deletes the csv and its diagnostics but not the trip being recorded`() {
        val trip = record(READING)
        assertFalse(files.delete(trip, trip.name))
        assertTrue(trip.csv.isFile && trip.diagnostics.isFile)
        assertTrue(files.delete(trip, "other.csv"))
        assertTrue(logs.listFiles()!!.isEmpty())
        assertNull(files.read(trip))
    }

    private companion object {
        const val VIN = "TESTVIN0000000001"
        const val READING = """{"t":1000,"reason":"connect","vin":"$VIN","dtcs":{"stored":["P0335"]}}"""
        const val NESTED = """{"t":2000,"reason":"manual","vin":null,"ecus":[{"VIN":"$VIN","text":"id testvin0000000001"}]}"""
    }
}
