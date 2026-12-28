package io.github.eliasmeireles.obdblackbox.session

import io.github.eliasmeireles.obdblackbox.i18n.text
import io.github.eliasmeireles.obdblackbox.domain.vehicle.VehicleProfile
import io.github.eliasmeireles.obdblackbox.data.SourceKind
import io.github.eliasmeireles.obdblackbox.data.VehicleDataSource
import io.github.eliasmeireles.obdblackbox.data.bridge.DiagnosticsReader
import io.github.eliasmeireles.obdblackbox.data.currentKind
import io.github.eliasmeireles.obdblackbox.data.logs.AppLog
import io.github.eliasmeireles.obdblackbox.data.logs.LogLevel
import io.github.eliasmeireles.obdblackbox.data.recording.RecorderFactory
import io.github.eliasmeireles.obdblackbox.data.recording.RecordingProblem
import io.github.eliasmeireles.obdblackbox.data.recording.SessionInfo
import io.github.eliasmeireles.obdblackbox.data.recording.SessionRecorder
import io.github.eliasmeireles.obdblackbox.data.recording.TelemetryRow
import io.github.eliasmeireles.obdblackbox.domain.Signal
import io.github.eliasmeireles.obdblackbox.domain.VehicleSnapshot
import io.github.eliasmeireles.obdblackbox.domain.alerts.Alert
import io.github.eliasmeireles.obdblackbox.domain.alerts.AlertRules
import io.github.eliasmeireles.obdblackbox.domain.events.RecordedEvent
import io.github.eliasmeireles.obdblackbox.domain.events.StallDetector
import io.github.eliasmeireles.obdblackbox.domain.fuel.FuelAdjustment
import io.github.eliasmeireles.obdblackbox.domain.fuel.FuelAdjustmentStore
import io.github.eliasmeireles.obdblackbox.domain.fuel.FuelHistoryStore
import io.github.eliasmeireles.obdblackbox.domain.fuel.FuelTracker
import io.github.eliasmeireles.obdblackbox.domain.fuel.TankFuel
import io.github.eliasmeireles.obdblackbox.domain.trip.TripStats
import io.github.eliasmeireles.obdblackbox.R
import java.util.UUID
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.plus

/** Reads the source, derives alerts/consumption/events, records every sample and exposes the live state. */
class MonitorSession(
    private val source: VehicleDataSource,
    private val recorders: RecorderFactory,
    private val scope: CoroutineScope,
    private val alertRules: AlertRules = AlertRules(),
    private val vehicle: VehicleProfile = VehicleProfile(),
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val clock: () -> Long = System::currentTimeMillis,
    private val newId: () -> String = { UUID.randomUUID().toString() },
    fuelHistoryStore: FuelHistoryStore = FuelHistoryStore.NONE,
    fuelAdjustmentStore: FuelAdjustmentStore = FuelAdjustmentStore.NONE,
    private val onEvent: (RecordedEvent) -> Unit = {},
    private val onAlerts: (alerts: List<Alert>, kind: SourceKind) -> Unit = { _, _ -> },
    private val log: AppLog = AppLog.NONE,
) {
    private val realFuel = FuelTracker(vehicle.fuelEstimator(), vehicle.tankCapacityL, fuelHistoryStore, fuelAdjustmentStore)
    private val simulatedFuel = FuelTracker(vehicle.fuelEstimator(), vehicle.tankCapacityL)

    /** Starts with the remembered average, so the range shows before the first reading arrives. */
    private val _state = MutableStateFlow(
        DashboardState(sourceKind = source.kind, fuelAdjustment = realFuel.adjustment).let {
            if (source.kind == SourceKind.OBD) it.copy(fuelRange = realFuel.currentRange(), fuelBasis = realFuel.basis) else it
        },
    )
    val state: StateFlow<DashboardState> = _state.asStateFlow()

    private val pendingMarks = AtomicInteger(0)

    /** When the last reading was processed (app clock), to know whether readings are flowing. */
    @Volatile private var lastReadingAt: Long? = null

    /** When the car last gave a reading with data or a diagnostic (app clock): a long silence ends the trip. */
    private var lastActivityAt = 0L
    private var stallDetector = StallDetector()
    private val eventDiagnostics = EventDiagnostics(source as? DiagnosticsReader)
    @Volatile private var job: Job? = null
    private var recorder: SessionRecorder? = null
    private var recorderKind: SourceKind? = null
    private var recording: SessionInfo? = null
    private var stopped = false

    /** The recording of the current trip; called when the car answers, so it opens another one after a long pause. */
    @Synchronized
    fun recordingSession(): SessionInfo {
        // Nobody would close a recording opened now.
        check(!stopped) { "the monitoring has stopped" }
        val kind = source.currentKind()
        val now = clock()
        val newTrip = now - lastActivityAt > TripStats.TRIP_GAP_MS
        lastActivityAt = now
        if (recorder == null || recorderKind != kind || newTrip) {
            // Forgotten first: if the next one cannot be opened (full phone), a later reading tries again.
            closeRecorder()
            stallDetector = StallDetector()
            eventDiagnostics.clear()
            recording = SessionInfo(newId(), kind, now, vehicle.name.ifBlank { text(R.string.my_car) })
            recorder = recorders.create(recording!!).also { opened ->
                _state.update { it.copy(recordingName = opened.name, sourceKind = kind, trip = TripStats(), eventCount = 0) }
            }
            recorderKind = kind
        }
        return recording!!
    }

    /** Stores a diagnostic reading in the current recording; throws when it could not be stored. */
    @Synchronized
    fun recordDiagnostic(json: String) {
        recordingSession()
        eventDiagnostics.store(json, recorder!!::recordDiagnostic)
    }

    @Synchronized
    private fun closeRecording() {
        closeRecorder()
        recording = null
        recorderKind = null
        _state.update { it.copy(recordingName = null) }
    }

    private fun closeRecorder() {
        runCatching { recorder.also { recorder = null }?.close() }.onFailure(::reportRecording)
    }

    /** Shows and logs a recording failure once, when it starts, changes or ends ([error] null). */
    private fun reportRecording(error: Throwable?) {
        val problem = error?.let(RecordingProblem::of)
        if (problem == _state.value.recordingProblem) return
        _state.update { it.copy(recordingProblem = problem) }
        // No message: it carries the file name, with the vehicle's name.
        if (error == null) log.log(LogLevel.INFO, "recording", "recording again")
        else log.log(LogLevel.WARN, "recording", "recording failed: $problem (${error.javaClass.simpleName})")
    }

    /**
     * Collects the source. A recording session (CSV + upload) opens at the first sample or diagnostic, and a new
     * one is opened after a pause longer than [TripStats.TRIP_GAP_MS] (another trip) or whenever the data kind changes, so
     * simulated and real samples never share a session.
     */
    fun start() {
        if (job?.isActive == true) return
        job = scope.launch(ioDispatcher) {
            try {
                source.snapshots().collect(::process)
            } finally {
                realFuel.flush()
                closeRecording()
            }
        }
    }

    /** The mark is written on the next sample, so it carries the values of that moment. */
    /**
     * Marks an event. While readings flow it is written with the next sample (~0.25 s later); when no reading arrived
     * recently (car off, adapter lost right at a failure) it is announced at once, so the black box still protects
     * the video around the tap.
     */
    fun markEvent() {
        val now = clock()
        val lastReading = lastReadingAt
        if (lastReading != null && now - lastReading <= LIVE_READING_MS) {
            pendingMarks.incrementAndGet()
            return
        }
        val event = RecordedEvent("marca_${_state.value.eventCount + 1}", now, automatic = false)
        _state.update { it.copy(eventCount = it.eventCount + 1, lastEvent = event) }
        announce(event)
    }

    private fun announce(event: RecordedEvent) {
        onEvent(event)
        job?.let { eventDiagnostics.onEvent(event, scope + it + ioDispatcher) }
    }

    /**
     * Ends the session for good; a new one is created to monitor again. The recording is closed here and not only when
     * the reading job ends, which may take seconds if it is blocked connecting to the adapter.
     */
    @Synchronized
    fun stop() {
        stopped = true
        job?.cancel()
        realFuel.flush()
        job = null
        closeRecording()
    }

    /** Synchronized with [recordingSession]: a diagnostic, from another thread, may close the recording in use. */
    @Synchronized
    private fun process(snapshot: VehicleSnapshot) {
        if (stopped) return
        // A bridge may keep sending empty samples with the ignition off; they are recorded but do not prolong the trip.
        val openFailure = runCatching {
            if (recorder == null || recorderKind != source.currentKind() || snapshot.values.isNotEmpty()) recordingSession()
        }.exceptionOrNull()
        lastReadingAt = clock()
        val fuel = (if (source.currentKind() == SourceKind.OBD) realFuel else simulatedFuel).advance(snapshot)
        val lph = fuel.litersPerHour
        val alerts = alertRules.evaluate(snapshot)
        onAlerts(alerts, source.currentKind())
        val event = nextEvent(snapshot)
        val row = TelemetryRow(snapshot, lph, alerts, event, fuel.range.litersLeft, fuel.range.rangeKm)
        // Losing the recording must not stop the dashboard, the events or the video.
        reportRecording(openFailure ?: runCatching { recorder!!.record(row) }.exceptionOrNull())
        event?.let(::announce)
        _state.update { current ->
            current.copy(
                snapshot = snapshot,
                fuelRateLph = lph,
                fuelBasis = fuel.basis,
                fuelRange = fuel.range,
                fuelAdjustment = realFuel.adjustment,
                instantKmPerLiter = fuel.kmPerLiter,
                trip = current.trip.advance(snapshot.timestampMs, snapshot[Signal.SPEED], lph),
                alerts = alerts,
                eventCount = current.eventCount + if (event != null) 1 else 0,
                lastEvent = event ?: current.lastEvent,
            )
        }
    }

    /** Refills are the person's word about the real car; they work with the car off and never touch a simulation. */
    fun refill(liters: Double?, full: Boolean, tank: TankFuel) = changeFuel { it.refill(liters, full, tank) }

    fun markFull(tank: TankFuel) = changeFuel { it.markFull(tank) }

    fun setTankFuel(tank: TankFuel) = changeFuel { it.setTank(tank) }

    fun undoRefill() = changeFuel { it.undoRefill() }

    fun averageAfter(next: FuelAdjustment): Double? = realFuel.averageAfter(next)

    private fun changeFuel(change: (FuelTracker) -> Unit) {
        change(realFuel)
        _state.update { current ->
            val next = current.copy(fuelAdjustment = realFuel.adjustment)
            if (current.sourceKind == SourceKind.OBD) next.copy(fuelRange = realFuel.currentRange(), fuelBasis = realFuel.basis) else next
        }
    }

    private fun nextEvent(snapshot: VehicleSnapshot): RecordedEvent? {
        val stopped = stallDetector.onSnapshot(snapshot)
        val manual = pendingMarks.getAndSet(0) > 0
        val number = _state.value.eventCount + 1
        return when {
            stopped != null -> RecordedEvent("${stopped.eventLabel}_$number", snapshot.timestampMs, automatic = true)
            manual -> RecordedEvent("marca_$number", snapshot.timestampMs, automatic = false)
            else -> null
        }
    }

    private companion object {
        /** A reading this recent means samples are flowing and a mark can wait for the next one. */
        const val LIVE_READING_MS = 3_000L
    }
}
