package io.github.eliasmeireles.obdblackbox.data.recording

import io.github.eliasmeireles.obdblackbox.data.SourceKind
import io.github.eliasmeireles.obdblackbox.domain.VehicleSnapshot
import io.github.eliasmeireles.obdblackbox.domain.alerts.Alert
import io.github.eliasmeireles.obdblackbox.domain.events.RecordedEvent

/** One recorded sample: raw signals plus what the app derived from them. */
data class TelemetryRow(
    val snapshot: VehicleSnapshot,
    val fuelRateLph: Double?,
    val alerts: List<Alert>,
    val event: RecordedEvent?,
    val fuelLitersEst: Double? = null,
    val fuelRangeKmEst: Double? = null,
)

/** Identity of one recording: a trip, or its part since the app started. */
data class SessionInfo(val id: String, val kind: SourceKind, val startedAtMs: Long, val vehicle: String = "")

interface SessionRecorder : AutoCloseable {
    val name: String

    /** Throws while readings are not being stored; the next ones must still be offered. */
    fun record(row: TelemetryRow)

    /** Stores one full ECU reading (JSON) durably before returning; throws when it could not be stored. */
    fun recordDiagnostic(json: String)
}

fun interface RecorderFactory {
    fun create(session: SessionInfo): SessionRecorder
}
