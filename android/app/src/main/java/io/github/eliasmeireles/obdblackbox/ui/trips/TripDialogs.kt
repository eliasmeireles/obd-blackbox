package io.github.eliasmeireles.obdblackbox.ui.trips

import io.github.eliasmeireles.obdblackbox.R
import io.github.eliasmeireles.obdblackbox.data.trips.TripFile
import io.github.eliasmeireles.obdblackbox.data.trips.TripShare
import io.github.eliasmeireles.obdblackbox.domain.format.formatPt
import io.github.eliasmeireles.obdblackbox.i18n.quantity
import io.github.eliasmeireles.obdblackbox.i18n.text
import io.github.eliasmeireles.obdblackbox.ui.theme.AppColors
import io.github.eliasmeireles.obdblackbox.ui.theme.DialogSystemBars
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch

/** Picks what goes to the Android share sheet. The VIN only goes when asked for. */
@Composable
internal fun ShareTripDialog(trip: TripFile, actions: TripActions, onDismiss: () -> Unit) {
    val diagnostics by produceState(0, trip) { value = actions.summary(trip)?.diagnostics ?: 0 }
    var csv by remember { mutableStateOf(true) }
    var withDiagnostics by remember { mutableStateOf(true) }
    var includeVin by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var skipped by remember { mutableIntStateOf(0) }
    val scope = rememberCoroutineScope()
    val sendsDiagnostics = withDiagnostics && diagnostics > 0
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = AppColors.SurfaceHigh,
        title = { DialogSystemBars(); Text(text(R.string.trip_share_title), color = AppColors.Text) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Option(text(R.string.trip_share_csv, (trip.sizeBytes / 1_000_000.0).formatPt(1)), csv) { csv = it }
                if (diagnostics > 0) Option(text(R.string.trip_share_diagnostics, diagnostics), withDiagnostics) { withDiagnostics = it }
                if (sendsDiagnostics) {
                    Option(text(R.string.trip_share_vin), includeVin, indent = 24.dp) { includeVin = it }
                    Text(text(R.string.trip_share_vin_hint), color = AppColors.Muted, fontSize = 13.sp, modifier = Modifier.padding(start = 72.dp))
                }
                if (skipped > 0) Text(quantity(R.plurals.trip_share_skipped, skipped, skipped), color = AppColors.Warning, fontSize = 13.sp)
            }
        },
        confirmButton = {
            TextButton(enabled = !busy && (csv || sendsDiagnostics), onClick = {
                busy = true
                scope.launch {
                    val export = actions.onShare(trip, TripShare(csv, sendsDiagnostics, includeVin))
                    busy = false
                    // Left open when something stayed behind, so the notice is still there after the share sheet.
                    skipped = export.skippedReadings
                    if (skipped == 0) onDismiss()
                }
            }) { Text(text(R.string.trip_share_choose)) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(text(R.string.msg_cancelar), color = AppColors.Muted) } },
    )
}

@Composable
private fun Option(label: String, checked: Boolean, indent: Dp = 0.dp, onChange: (Boolean) -> Unit) {
    Row(
        Modifier.fillMaxWidth().toggleable(checked, role = Role.Checkbox, onValueChange = onChange).padding(start = indent),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Checkbox(checked, onCheckedChange = null, modifier = Modifier.padding(12.dp))
        Text(label, color = AppColors.Text)
    }
}

@Composable
internal fun DeleteTripDialog(trip: TripFile, uploads: Boolean, actions: TripActions, onDismiss: () -> Unit) {
    var failed by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = AppColors.SurfaceHigh,
        title = { DialogSystemBars(); Text(text(R.string.trip_delete_title), color = AppColors.Text) },
        text = {
            Column {
                Text(text(R.string.trip_delete_text, tripTitle(trip)), color = AppColors.Muted)
                if (uploads) Text(text(R.string.trip_delete_server), color = AppColors.Muted)
                if (failed) Text(text(R.string.trip_delete_failed), color = AppColors.Critical)
            }
        },
        confirmButton = {
            TextButton(onClick = { scope.launch { if (actions.onDelete(trip)) onDismiss() else failed = true } }) {
                Text(text(R.string.msg_apagar), color = AppColors.Critical)
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(text(R.string.msg_cancelar), color = AppColors.Muted) } },
    )
}
