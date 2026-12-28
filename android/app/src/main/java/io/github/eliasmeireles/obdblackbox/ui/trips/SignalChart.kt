package io.github.eliasmeireles.obdblackbox.ui.trips

import io.github.eliasmeireles.obdblackbox.R
import io.github.eliasmeireles.obdblackbox.domain.Signal
import io.github.eliasmeireles.obdblackbox.domain.SignalCodes
import io.github.eliasmeireles.obdblackbox.domain.format.formatPt
import io.github.eliasmeireles.obdblackbox.domain.trip.Trip
import io.github.eliasmeireles.obdblackbox.domain.trip.TripEvent
import io.github.eliasmeireles.obdblackbox.domain.trip.chartLines
import io.github.eliasmeireles.obdblackbox.i18n.TextResources
import io.github.eliasmeireles.obdblackbox.i18n.text
import io.github.eliasmeireles.obdblackbox.ui.diagnostics.DiagnosticLabels
import io.github.eliasmeireles.obdblackbox.ui.theme.AppColors
import io.github.eliasmeireles.obdblackbox.ui.theme.TabularNumbers
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.text.SimpleDateFormat
import java.util.Date
import kotlin.math.abs

/** One signal over [rows] of the trip, from its lowest to its highest reading, with the events marked. */
@Composable
internal fun SignalChart(trip: Trip, signal: Signal, rows: IntRange, modifier: Modifier = Modifier, onEvent: ((TripEvent) -> Unit)? = null) {
    val stats = remember(trip, signal, rows) { trip.stats(signal, rows) }
    Column(modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(AppColors.Surface).padding(horizontal = 14.dp, vertical = 10.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.Bottom) {
            Text(signal.label, color = AppColors.Text, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
            Text(signal.unit, color = AppColors.Muted, fontSize = 13.sp)
        }
        if (stats == null) {
            Text(text(R.string.trip_no_chart), color = AppColors.Muted, fontSize = 13.sp)
            return@Column
        }
        if (SignalCodes.isCode(signal)) {
            remember(trip, signal, rows) { trip.shares(signal, rows) }.forEach { (code, share) ->
                val percent = if (share < 0.01) "<1" else (share * 100).formatPt(0)
                Text("${DiagnosticLabels.reading(signal.csvColumn, code.toDouble(), 0)} · $percent%", color = AppColors.Text, fontSize = 14.sp)
            }
            return@Column
        }
        fun shown(value: Double) = value.formatPt(signal.decimals)
        Text(
            text(R.string.trip_min_avg_max, shown(stats.min.toDouble()), shown(stats.average), shown(stats.max.toDouble())),
            color = AppColors.Muted, fontSize = 13.sp, style = TabularNumbers,
        )
        val events = remember(trip, rows) { trip.events.filter { it.row in rows } }
        val start = trip.positions[rows.first]
        val width = (trip.positions[rows.last] - start).coerceAtLeast(1)
        fun x(row: Int) = (trip.positions[row] - start).toFloat() / width
        val taps = if (onEvent == null || events.isEmpty()) Modifier else Modifier.pointerInput(trip, rows) {
            detectTapGestures { tap ->
                events.minByOrNull { abs(x(it.row) * size.width - tap.x) }
                    ?.takeIf { abs(x(it.row) * size.width - tap.x) <= TAP_REACH.toPx() }?.let(onEvent)
            }
        }
        Box(
            Modifier.fillMaxWidth().padding(top = 8.dp).height(96.dp).then(taps).drawWithCache {
                val lines = trip.chartLines(signal, rows, size.width.toInt())
                val range = (stats.max - stats.min).takeIf { it > 0 }
                val top = DOT_RADIUS.toPx() * 2
                val height = size.height - top
                // A signal that never changed is drawn in the middle.
                fun y(value: Float) = top + height * (1 - (range?.let { (value - stats.min) / it } ?: 0.5f))
                val path = Path()
                lines.forEach { line ->
                    line.forEachIndexed { index, point ->
                        if (index == 0) path.moveTo(point.x * size.width, y(point.value))
                        path.lineTo(point.x * size.width, y(point.value))
                    }
                }
                val dashes = PathEffect.dashPathEffect(floatArrayOf(4.dp.toPx(), 4.dp.toPx()))
                val pauses = trip.pauses.filter { it in rows && it != rows.first }
                onDrawBehind {
                    listOf(top, top + height / 2, size.height).forEach { drawLine(AppColors.Line, Offset(0f, it), Offset(size.width, it), 1f) }
                    pauses.forEach { drawLine(AppColors.Muted, Offset(x(it) * size.width, top), Offset(x(it) * size.width, size.height), 2.dp.toPx()) }
                    drawPath(path, AppColors.Accent, style = Stroke(1.5.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
                    events.forEach { event ->
                        val at = x(event.row) * size.width
                        drawLine(eventColor(event.label), Offset(at, top), Offset(at, size.height), 1.5.dp.toPx(), pathEffect = dashes)
                        drawCircle(eventColor(event.label), DOT_RADIUS.toPx(), Offset(at, DOT_RADIUS.toPx()))
                    }
                }
            },
        )
        TimeAxis(trip, rows)
    }
}

@Composable
private fun TimeAxis(trip: Trip, rows: IntRange) {
    val labels = remember(trip, rows) {
        val (first, last) = trip.times[rows.first] to trip.times[rows.last]
        val pattern = when {
            last - first > DAY_MS -> "dd/MM HH:mm"
            last - first > SHORT_MS -> "HH:mm"
            else -> "HH:mm:ss"
        }
        val format = SimpleDateFormat(pattern, TextResources.locale())
        listOf(0f, 0.5f, 1f).map { format.format(Date(trip.times[trip.rowAt(it, rows)])) }
    }
    Row(Modifier.fillMaxWidth().padding(top = 4.dp), horizontalArrangement = Arrangement.SpaceBetween) {
        labels.forEach { Text(it, color = AppColors.Muted, fontSize = 11.sp, style = TabularNumbers) }
    }
}

internal fun eventColor(label: String): Color = when {
    label.startsWith(STALL_TAG) -> AppColors.Warning
    label.startsWith("marca_") -> AppColors.Good
    else -> AppColors.Muted
}

private val DOT_RADIUS = 4.dp
private val TAP_REACH = 24.dp
private const val DAY_MS = 86_400_000L

/** Below this the axis needs seconds. */
private const val SHORT_MS = 5 * 60_000L
