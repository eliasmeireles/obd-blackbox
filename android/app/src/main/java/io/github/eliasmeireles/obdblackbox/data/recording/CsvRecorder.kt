package io.github.eliasmeireles.obdblackbox.data.recording

import java.io.File

/**
 * Rows wait in memory and are appended every [FLUSH_EVERY_ROWS]. When that fails (full phone) they are kept and tried
 * again, so the same file continues once there is space. [record] throws for as long as rows are not reaching the file.
 */
class CsvRecorder(
    override val name: String,
    private val file: File,
    private val diagnostics: DiagnosticFile,
    private val format: CsvFormat = CsvFormat(),
) : SessionRecorder {
    private val pending = ArrayDeque<String>()
    private var headerWritten = false
    private var rowsSinceFlush = 0
    private var failure: Throwable? = null

    init {
        flush()
    }

    override fun record(row: TelemetryRow) {
        pending.addLast(format.line(row))
        if (pending.size > MAX_PENDING_ROWS) pending.removeFirst()
        rowsSinceFlush++
        // Events are flushed right away: they matter most if the phone dies right after.
        if (row.event != null || rowsSinceFlush >= FLUSH_EVERY_ROWS) flush()
        failure?.let { throw it }
    }

    override fun recordDiagnostic(json: String) = diagnostics.append(json)

    override fun close() {
        if (!headerWritten || pending.isNotEmpty()) flush()
        failure?.let { throw it }
    }

    private fun flush() {
        rowsSinceFlush = 0
        val lines = if (headerWritten) pending else listOf(format.header) + pending
        failure = runCatching { file.appendWhole(lines.joinToString("") { "$it\n" }) }.exceptionOrNull()
        if (failure == null) {
            headerWritten = true
            pending.clear()
        }
    }

    private companion object {
        const val FLUSH_EVERY_ROWS = 25

        /** About 20 minutes of readings; past it the oldest are dropped. */
        const val MAX_PENDING_ROWS = 4_800
    }
}
