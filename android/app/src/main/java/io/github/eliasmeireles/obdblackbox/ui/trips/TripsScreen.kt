package io.github.eliasmeireles.obdblackbox.ui.trips

import io.github.eliasmeireles.obdblackbox.R
import io.github.eliasmeireles.obdblackbox.data.SourceKind
import io.github.eliasmeireles.obdblackbox.data.elm.DiagnosticSnapshot
import io.github.eliasmeireles.obdblackbox.data.trips.TripExport
import io.github.eliasmeireles.obdblackbox.data.trips.TripFile
import io.github.eliasmeireles.obdblackbox.data.trips.TripShare
import io.github.eliasmeireles.obdblackbox.data.trips.TripSummary
import io.github.eliasmeireles.obdblackbox.data.video.VideoNames
import io.github.eliasmeireles.obdblackbox.domain.format.formatPt
import io.github.eliasmeireles.obdblackbox.domain.trip.Trip
import io.github.eliasmeireles.obdblackbox.i18n.TextResources
import io.github.eliasmeireles.obdblackbox.i18n.quantity
import io.github.eliasmeireles.obdblackbox.i18n.text
import io.github.eliasmeireles.obdblackbox.ui.ScreenHeader
import io.github.eliasmeireles.obdblackbox.ui.elapsed
import io.github.eliasmeireles.obdblackbox.ui.theme.AppColors
import io.github.eliasmeireles.obdblackbox.ui.theme.TabularNumbers
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.text.SimpleDateFormat
import java.util.Date

/** What the Viagens screen can do; the suspending ones read files off the main thread. */
class TripActions(
    val onRefresh: () -> Unit,
    val summary: suspend (TripFile) -> TripSummary?,
    val open: suspend (TripFile) -> OpenTrip?,
    val onShare: suspend (TripFile, TripShare) -> TripExport,
    val onDelete: suspend (TripFile) -> Boolean,
)

/** A trip read from disk with its stored ECU readings. */
class OpenTrip(val trip: Trip, val diagnostics: List<DiagnosticSnapshot>)

/** The trips recorded on the phone, newest first, and the charts of the one opened. Works without a server. */
@Composable
fun TripsScreen(trips: List<TripFile>, recordingName: String?, uploads: Boolean, actions: TripActions, onHome: () -> Unit) {
    var openName by rememberSaveable { mutableStateOf<String?>(null) }
    var sharing by remember { mutableStateOf<TripFile?>(null) }
    var deleting by remember { mutableStateOf<TripFile?>(null) }
    val listState = rememberLazyListState()
    LaunchedEffect(openName, recordingName) { actions.onRefresh() }

    val open = trips.firstOrNull { it.name == openName }
    if (open == null) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            ScreenHeader(text(R.string.msg_painel_298), text(R.string.trips), onHome)
            LazyColumn(Modifier.fillMaxSize(), listState, verticalArrangement = Arrangement.spacedBy(8.dp)) {
                item {
                    Text(
                        text(if (trips.isEmpty()) R.string.trips_empty else if (uploads) R.string.trips_intro_server else R.string.trips_intro),
                        color = AppColors.Muted, fontSize = 13.sp,
                    )
                }
                items(trips, key = { it.name }) { trip ->
                    TripCard(trip, trip.name == recordingName, actions, onOpen = { openName = trip.name }, onShare = { sharing = trip }, onDelete = { deleting = trip })
                }
            }
        }
    } else {
        TripDetailScreen(
            open, recording = open.name == recordingName, actions = actions,
            onBack = { openName = null }, onShare = { sharing = open }, onDelete = { deleting = open },
        )
    }
    sharing?.let { trip -> ShareTripDialog(trip, actions, onDismiss = { sharing = null }) }
    deleting?.let { trip -> DeleteTripDialog(trip, uploads, actions, onDismiss = { deleting = null }) }
}

@Composable
private fun TripCard(trip: TripFile, recording: Boolean, actions: TripActions, onOpen: () -> Unit, onShare: () -> Unit, onDelete: () -> Unit) {
    val summary by produceState<Result<TripSummary?>?>(null, trip) { value = Result.success(actions.summary(trip)) }
    val read = summary?.getOrNull()
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(AppColors.Surface).padding(horizontal = 14.dp, vertical = 10.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(tripTitle(trip), color = AppColors.Text, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
            if (recording) Text(text(R.string.trip_recording), color = AppColors.Critical, fontSize = 12.sp)
        }
        when {
            summary == null -> Text(text(R.string.trip_reading), color = AppColors.Muted, fontSize = 13.sp)
            read == null -> Text(text(R.string.trip_unreadable), color = AppColors.Warning, fontSize = 13.sp)
            !read.hasReadings -> Text(text(R.string.trip_no_readings), color = AppColors.Warning, fontSize = 13.sp)
            else -> Text(totals(read), color = AppColors.Muted, fontSize = 13.sp, style = TabularNumbers)
        }
        Text(contents(trip, read), color = AppColors.Muted, fontSize = 13.sp)
        read?.events?.firstOrNull { it.startsWith(STALL_TAG) }?.let { Text(eventName(it), color = AppColors.Warning, fontSize = 13.sp) }
        Row(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
            TextButton(onClick = onOpen, enabled = summary == null || read?.hasReadings == true || (read?.diagnostics ?: 0) > 0) { Text(text(R.string.trip_view)) }
            TextButton(onClick = onShare) { Text(text(R.string.msg_compartilhar), color = AppColors.Accent) }
            if (recording) Text(text(R.string.trip_recording_hint), color = AppColors.Muted, fontSize = 12.sp)
            else TextButton(onClick = onDelete) { Text(text(R.string.delete), color = AppColors.Muted) }
        }
    }
}

private fun totals(summary: TripSummary): String {
    val average = summary.averageKmPerLiter?.let { " (${it.formatPt(1)} ${text(R.string.unit_economy)})" }.orEmpty()
    return "${elapsed(summary.durationMs)} · ${summary.distanceKm.formatPt(1)} ${text(R.string.unit_distance)} · " +
        "~${summary.fuelUsedL.formatPt(2)} ${text(R.string.unit_liters)}$average"
}

private fun contents(trip: TripFile, summary: TripSummary?): String = buildList {
    if (trip.vehicle.isNotBlank()) add(trip.vehicle)
    if (summary != null) {
        val events = summary.events.size
        add(if (events == 0) text(R.string.trip_no_events) else quantity(R.plurals.trip_event_count, events, events))
        if (summary.diagnostics > 0) add(quantity(R.plurals.trip_diagnostic_count, summary.diagnostics, summary.diagnostics))
    }
}.joinToString(" · ")

internal fun tripTitle(trip: TripFile): String = "${tripDate(trip)} · ${tripKind(trip)}"

internal fun tripKind(trip: TripFile): String = text(if (trip.kind == SourceKind.SIMULATION) R.string.trip_simulation else R.string.trip_real_car)

internal fun tripDate(trip: TripFile): String = SimpleDateFormat("dd/MM/yyyy HH:mm", TextResources.locale()).format(Date(trip.startedAtMs))

internal fun eventName(label: String): String = VideoNames.describe(label).replaceFirstChar { it.uppercase() }

internal const val STALL_TAG = "desligou_sozinho"
