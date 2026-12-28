package io.github.eliasmeireles.obdblackbox.ui.trips

import io.github.eliasmeireles.obdblackbox.R
import io.github.eliasmeireles.obdblackbox.data.elm.DiagnosticSnapshot
import io.github.eliasmeireles.obdblackbox.data.trips.TripFile
import io.github.eliasmeireles.obdblackbox.domain.Signal
import io.github.eliasmeireles.obdblackbox.domain.format.formatPt
import io.github.eliasmeireles.obdblackbox.domain.format.formatPtOrDash
import io.github.eliasmeireles.obdblackbox.domain.trip.Trip
import io.github.eliasmeireles.obdblackbox.domain.trip.TripEvent
import io.github.eliasmeireles.obdblackbox.i18n.text
import io.github.eliasmeireles.obdblackbox.ui.ScreenHeader
import io.github.eliasmeireles.obdblackbox.ui.clockTime
import io.github.eliasmeireles.obdblackbox.ui.diagnostics.SectionTitle
import io.github.eliasmeireles.obdblackbox.ui.diagnostics.diagnosticRows
import io.github.eliasmeireles.obdblackbox.ui.elapsed
import io.github.eliasmeireles.obdblackbox.ui.theme.AppColors
import io.github.eliasmeireles.obdblackbox.ui.theme.TabularNumbers
import android.content.res.Configuration
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** Totals, events, one chart per signal and the ECU readings of a trip; an event opens the minute around it. */
@Composable
internal fun TripDetailScreen(file: TripFile, recording: Boolean, actions: TripActions, onBack: () -> Unit, onShare: () -> Unit, onDelete: () -> Unit) {
    // Keyed by name: a trip still being recorded grows, and reading it again would throw the person back to the top.
    val loaded by produceState<Result<OpenTrip?>?>(null, file.name) { value = Result.success(actions.open(file)) }
    var eventRow by rememberSaveable(file.name) { mutableStateOf<Int?>(null) }
    var expanded by rememberSaveable(file.name) { mutableStateOf<Int?>(null) }
    val listState = rememberLazyListState()
    val columns = if (LocalConfiguration.current.orientation == Configuration.ORIENTATION_LANDSCAPE) 2 else 1
    val open = loaded?.getOrNull()
    val event = open?.trip?.events?.firstOrNull { it.row == eventRow }
    BackHandler { if (event != null) eventRow = null else onBack() }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (open != null && event != null) {
            ScreenHeader(text(R.string.trip_back_to_trip), "${eventName(event.label)} · ${clockTime(event.timestampMs)}") { eventRow = null }
            val rows = remember(open, event) { open.trip.around(event) }
            LazyColumn(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(8.dp)) { charts(open.trip, rows, columns) }
            return@Column
        }
        ScreenHeader(text(R.string.trip_back), tripDate(file), onBack)
        LazyColumn(Modifier.fillMaxSize(), listState, verticalArrangement = Arrangement.spacedBy(8.dp)) {
            item {
                Text(listOf(tripKind(file), file.vehicle).filter { it.isNotBlank() }.joinToString(" · "), color = AppColors.Muted, fontSize = 13.sp)
            }
            when {
                loaded == null -> item { Text(text(R.string.trip_reading), color = AppColors.Muted) }
                open == null -> item { Text(text(R.string.trip_unreadable), color = AppColors.Warning) }
                else -> {
                    if (open.trip.times.isEmpty()) {
                        item { Text(text(R.string.trip_no_readings), color = AppColors.Warning) }
                    } else {
                        item { Totals(open.trip) }
                        events(open.trip) { eventRow = it.row }
                        item { SectionTitle(text(R.string.trip_signals)) }
                        if (open.trip.pauses.isNotEmpty()) item { Text(text(R.string.trip_paused_note), color = AppColors.Muted, fontSize = 13.sp) }
                        charts(open.trip, open.trip.rows, columns) { eventRow = it.row }
                    }
                    diagnostics(open.diagnostics, expanded) { expanded = if (expanded == it) null else it }
                }
            }
            item {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    TextButton(onClick = onShare) { Text(text(R.string.msg_compartilhar), color = AppColors.Accent) }
                    if (recording) Text(text(R.string.trip_recording_hint), color = AppColors.Muted, fontSize = 13.sp)
                    else TextButton(onClick = onDelete) { Text(text(R.string.delete), color = AppColors.Muted) }
                }
            }
        }
    }
}

@Composable
private fun Totals(trip: Trip) {
    val stats = trip.stats
    val totals = listOf(
        text(R.string.trip_duration) to elapsed(trip.durationMs),
        text(R.string.trip_distance) to "${stats.distanceKm.formatPt(1)} ${text(R.string.unit_distance)}",
        text(R.string.msg_consumo) to "~${stats.fuelUsedL.formatPt(2)} ${text(R.string.unit_liters)}",
        text(R.string.trip_average) to "${stats.averageKmPerLiter.formatPtOrDash(1)} ${text(R.string.unit_economy)}",
    )
    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(AppColors.Surface).padding(horizontal = 14.dp, vertical = 10.dp)) {
        totals.forEach { (label, value) ->
            Column(Modifier.weight(1f)) {
                Text(label, color = AppColors.Muted, fontSize = 12.sp, maxLines = 1)
                Text(value, color = AppColors.Text, fontSize = 15.sp, style = TabularNumbers, maxLines = 1)
            }
        }
    }
}

private fun LazyListScope.events(trip: Trip, onEvent: (TripEvent) -> Unit) {
    if (trip.events.isEmpty()) return
    item { SectionTitle(text(R.string.trip_events)) }
    items(trip.events) { event ->
        Row(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).background(AppColors.Surface).clickable { onEvent(event) }.padding(horizontal = 12.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Box(Modifier.size(10.dp).clip(CircleShape).background(eventColor(event.label)))
            Text("${clockTime(event.timestampMs)} · ${eventName(event.label)}", color = AppColors.Text, fontSize = 14.sp, modifier = Modifier.weight(1f))
            Text(text(R.string.trip_view_minute), color = AppColors.Accent, fontSize = 14.sp, fontWeight = FontWeight.Medium)
        }
    }
}

private fun LazyListScope.charts(trip: Trip, rows: IntRange, columns: Int, onEvent: ((TripEvent) -> Unit)? = null) {
    items(Signal.entries.filter { it in trip.signals }.chunked(columns), key = { it.first().name }) { signals ->
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            signals.forEach { SignalChart(trip, it, rows, Modifier.weight(1f), onEvent) }
            if (signals.size < columns) Spacer(Modifier.weight(1f))
        }
    }
}

private fun LazyListScope.diagnostics(readings: List<DiagnosticSnapshot>, expanded: Int?, onToggle: (Int) -> Unit) {
    item { SectionTitle(text(R.string.trip_diagnostics)) }
    if (readings.isEmpty()) item { Text(text(R.string.trip_no_diagnostics), color = AppColors.Muted, fontSize = 13.sp) }
    readings.forEachIndexed { index, reading ->
        item { DiagnosticCard(reading, index == expanded) { onToggle(index) } }
        if (index == expanded) diagnosticRows(reading)
    }
}

@Composable
private fun DiagnosticCard(reading: DiagnosticSnapshot, expanded: Boolean, onToggle: () -> Unit) {
    val codes = (reading.stored.orEmpty() + reading.pending.orEmpty() + reading.permanent.orEmpty()).distinct()
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(AppColors.Surface).clickable(onClick = onToggle).padding(horizontal = 14.dp, vertical = 10.dp),
    ) {
        Text("${clockTime(reading.t)} · ${reasonName(reading.reason)}", color = AppColors.Text, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
        val found = if (codes.isEmpty()) text(R.string.trip_no_codes) else text(R.string.trip_codes, codes.joinToString(", "))
        Text(if (reading.milOn == true) "$found · ${text(R.string.trip_lamp_on)}" else found, color = AppColors.Muted, fontSize = 13.sp)
        Text(text(if (expanded) R.string.trip_hide else R.string.trip_show_all), color = AppColors.Accent, fontSize = 14.sp, modifier = Modifier.padding(top = 6.dp))
    }
}

private fun reasonName(reason: String): String = when (reason) {
    "connect" -> text(R.string.trip_reason_connect)
    "manual" -> text(R.string.trip_reason_manual)
    "event" -> text(R.string.trip_reason_event)
    "before_clear" -> text(R.string.trip_reason_before_clear)
    "after_clear" -> text(R.string.trip_reason_after_clear)
    else -> reason.replace('_', ' ')
}
