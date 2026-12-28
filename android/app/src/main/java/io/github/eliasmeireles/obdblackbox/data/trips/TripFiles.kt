package io.github.eliasmeireles.obdblackbox.data.trips

import io.github.eliasmeireles.obdblackbox.data.SourceKind
import io.github.eliasmeireles.obdblackbox.data.elm.ReceivedDiagnostic
import io.github.eliasmeireles.obdblackbox.domain.trip.Trip
import java.io.File
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/** A recorded trip on the phone, described by its file name alone; the readings are only read when needed. */
data class TripFile(val csv: File, val vehicle: String, val kind: SourceKind, val startedAtMs: Long, val sizeBytes: Long) {
    val name: String get() = csv.name

    /** Written next to the CSV by DiagnosticFile; absent when nothing was read from the ECU. */
    val diagnostics: File get() = File(csv.parentFile, "${csv.nameWithoutExtension}.diagnostics.jsonl")
}

data class TripSummary(
    val durationMs: Long,
    val distanceKm: Double,
    val fuelUsedL: Double,
    val averageKmPerLiter: Double?,
    val events: List<String>,
    val diagnostics: Int,
    val hasReadings: Boolean,
)

/** What the person picked to share. */
data class TripShare(val csv: Boolean, val diagnostics: Boolean, val includeVin: Boolean)

/** The files to hand over; [skippedReadings] could not be cleaned of the VIN and were left out. */
data class TripExport(val files: List<File>, val skippedReadings: Int)

/** Lists, reads, prepares for sharing and deletes the trips in [directory]. [shareDirectory] holds temporary copies. */
class TripFiles(private val directory: File, private val shareDirectory: File, private val zone: ZoneId = ZoneId.systemDefault()) {
    fun list(): List<TripFile> = directory.listFiles().orEmpty().mapNotNull(::parse).sortedByDescending { it.startedAtMs }

    private fun parse(file: File): TripFile? {
        val (vehicle, kind, stamp) = NAME.matchEntire(file.name)?.destructured ?: return null
        val startedAt = runCatching { LocalDateTime.parse(stamp, STAMP) }.getOrNull() ?: return null
        return TripFile(
            file, vehicle.replace('_', ' '), SourceKind.entries.first { it.fileTag == kind },
            startedAt.atZone(zone).toInstant().toEpochMilli(), file.length(),
        )
    }

    /** Null when the file cannot be read, for example because it was deleted meanwhile. */
    fun read(trip: TripFile): Trip? = runCatching { trip.csv.bufferedReader().use(TripCsv::read) }.getOrNull()

    fun summary(trip: TripFile): TripSummary? = read(trip)?.let {
        TripSummary(
            it.durationMs, it.stats.distanceKm, it.stats.fuelUsedL, it.stats.averageKmPerLiter,
            it.events.map { event -> event.label }, readingLines(trip).size, it.times.isNotEmpty(),
        )
    }

    fun diagnostics(trip: TripFile): List<ReceivedDiagnostic> =
        readingLines(trip).mapNotNull { runCatching { ReceivedDiagnostic.parse(it) }.getOrNull() }

    private fun readingLines(trip: TripFile): List<String> =
        runCatching { trip.diagnostics.readLines().filter { it.isNotBlank() } }.getOrDefault(emptyList())

    fun export(trip: TripFile, share: TripShare): TripExport {
        val files = mutableListOf<File>()
        var skipped = 0
        if (share.csv) files.add(trip.csv)
        if (share.diagnostics && trip.diagnostics.isFile) {
            if (share.includeVin) {
                files.add(trip.diagnostics)
            } else {
                val lines = readingLines(trip)
                val clean = VinRemoval.clean(lines)
                skipped = lines.size - clean.size
                if (clean.isNotEmpty()) files.add(temporaryCopy(trip.diagnostics.name, clean))
            }
        }
        return TripExport(files, skipped)
    }

    /** Old copies go away on the next export; recent ones stay, as another app may still be reading them. */
    private fun temporaryCopy(name: String, lines: List<String>): File {
        shareDirectory.mkdirs()
        val limit = System.currentTimeMillis() - COPY_LIFETIME_MS
        shareDirectory.listFiles { file -> file.lastModified() < limit }?.forEach { it.delete() }
        return File(shareDirectory, name).apply { writeText(lines.joinToString("") { "$it\n" }) }
    }

    /**
     * Deletes the CSV and its diagnostics, unless it is the one being recorded. The diagnostics go first: they carry
     * the VIN and would be out of reach without the CSV that lists the trip.
     */
    fun delete(trip: TripFile, recordingName: String?): Boolean {
        if (trip.name == recordingName) return false
        return listOf(trip.diagnostics, trip.csv).all { it.delete() || !it.exists() }
    }

    private companion object {
        /** Written by FileRecorderFactory; the first versions had no vehicle and no session id. */
        val NAME = Regex("""obd-(?:(.*)-)?(sim|obd)-(\d{8}-\d{6})(?:-[^-]+)?\.csv""")
        val STAMP: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss")
        const val COPY_LIFETIME_MS = 3_600_000L
    }
}
