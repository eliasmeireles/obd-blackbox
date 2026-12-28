package io.github.eliasmeireles.obdblackbox.session

import io.github.eliasmeireles.obdblackbox.data.bridge.DiagnosticsReader
import io.github.eliasmeireles.obdblackbox.domain.events.EngineStop
import io.github.eliasmeireles.obdblackbox.domain.events.RecordedEvent
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject

/**
 * Asks for a full ECU reading after a stall or a manual mark and links the stored reading to those events.
 * It waits [QUIET_MS] after the last event, so those seconds keep every sample and events in a row share one reading.
 */
class EventDiagnostics(private val reader: DiagnosticsReader?) {
    private val pending = mutableListOf<RecordedEvent>()

    /** [scope] is the running session: stopping it also gives up the reading. */
    fun onEvent(event: RecordedEvent, scope: CoroutineScope) {
        if (reader == null || event.label.startsWith(EngineStop.KEY_OFF.eventLabel)) return
        synchronized(pending) { pending += event }
        scope.launch {
            repeat(MAX_ATTEMPTS) {
                delay(QUIET_MS)
                // Already in a stored reading, or a newer event will ask for one.
                if (synchronized(pending) { pending.lastOrNull() } !== event) return@launch
                reader.requestDiagnostics(REASON)
            }
        }
    }

    /**
     * Stores [json] with the events that came before it, whatever its reason: after a lost link the reading made on
     * connecting is the first one. When [store] throws, the events wait for the next reading.
     */
    fun store(json: String, store: (String) -> Unit) {
        if (synchronized(pending) { pending.isEmpty() }) return store(json)
        val reading = JSONObject(json)
        val events = synchronized(pending) { pending.filter { it.timestampMs <= reading.getLong("t") } }
        if (events.isEmpty()) return store(json)
        reading.put("events", JSONArray(events.map { JSONObject().put("t", it.timestampMs).put("label", it.label).put("automatic", it.automatic) }))
        store(reading.toString())
        synchronized(pending) { pending -= events.toSet() }
    }

    /** Another trip: its readings say nothing about the events of the previous one. */
    fun clear() = synchronized(pending) { pending.clear() }

    private companion object {
        const val REASON = "event"
        const val QUIET_MS = 10_000L
        const val MAX_ATTEMPTS = 3
    }
}
