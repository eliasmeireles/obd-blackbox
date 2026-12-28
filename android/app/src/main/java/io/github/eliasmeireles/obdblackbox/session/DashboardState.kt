package io.github.eliasmeireles.obdblackbox.session

import io.github.eliasmeireles.obdblackbox.data.SourceKind
import io.github.eliasmeireles.obdblackbox.data.recording.RecordingProblem
import io.github.eliasmeireles.obdblackbox.domain.VehicleSnapshot
import io.github.eliasmeireles.obdblackbox.domain.alerts.Alert
import io.github.eliasmeireles.obdblackbox.domain.events.RecordedEvent
import io.github.eliasmeireles.obdblackbox.domain.trip.TripStats
import io.github.eliasmeireles.obdblackbox.domain.fuel.FuelAdjustment
import io.github.eliasmeireles.obdblackbox.domain.fuel.FuelBasis
import io.github.eliasmeireles.obdblackbox.domain.fuel.FuelRange

data class DashboardState(
    val sourceKind: SourceKind,
    val snapshot: VehicleSnapshot? = null,
    val fuelRateLph: Double? = null,
    val fuelBasis: FuelBasis = FuelBasis.ESTIMATED,
    val fuelRange: FuelRange = FuelRange(),
    /** Always of the real car, also while simulating. */
    val fuelAdjustment: FuelAdjustment = FuelAdjustment(),
    val instantKmPerLiter: Double? = null,
    val trip: TripStats = TripStats(),
    val alerts: List<Alert> = emptyList(),
    val eventCount: Int = 0,
    val lastEvent: RecordedEvent? = null,
    val recordingName: String? = null,
    val recordingProblem: RecordingProblem? = null,
)
