package io.github.eliasmeireles.obdblackbox.data.upload

import io.github.eliasmeireles.obdblackbox.i18n.text
import io.github.eliasmeireles.obdblackbox.R
import io.github.eliasmeireles.obdblackbox.data.recording.RecorderFactory
import io.github.eliasmeireles.obdblackbox.data.recording.SessionInfo
import io.github.eliasmeireles.obdblackbox.data.recording.SessionRecorder
import io.github.eliasmeireles.obdblackbox.data.recording.TelemetryRow

/** Puts every sample in the upload queue; the [Uploader] sends it when there is internet. */
class QueueRecorder(
    private val session: SessionInfo,
    private val queue: UploadQueue,
    private val signal: UploadSignal? = null,
) : SessionRecorder {
    private var registered = false

    override val name: String = text(R.string.msg_fila_value, (session.id).toString())

    override fun record(row: TelemetryRow) {
        register()
        queue.enqueue(session.id, row.snapshot.timestampMs, UploadPayload.sample(row))
        signal?.notifyQueued()
    }

    override fun recordDiagnostic(json: String) {
        register()
        queue.enqueueDiagnostic(session.id, json)
        signal?.notifyQueued()
    }

    override fun close() = Unit

    /** Before the first item, and again if it fails: the server refuses items of a session it does not know. */
    private fun register() {
        if (registered) return
        queue.addSession(session)
        registered = true
    }

    companion object {
        fun factory(queue: UploadQueue, signal: UploadSignal? = null) = RecorderFactory { QueueRecorder(it, queue, signal) }
    }
}
