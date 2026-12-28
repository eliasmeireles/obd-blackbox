package io.github.eliasmeireles.obdblackbox.ui.diagnostics

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.eliasmeireles.obdblackbox.R
import io.github.eliasmeireles.obdblackbox.domain.format.formatPt
import io.github.eliasmeireles.obdblackbox.domain.fuel.FuelAdjustment
import io.github.eliasmeireles.obdblackbox.domain.fuel.Refill
import io.github.eliasmeireles.obdblackbox.i18n.text
import io.github.eliasmeireles.obdblackbox.ui.theme.AppColors
import io.github.eliasmeireles.obdblackbox.ui.theme.DialogSystemBars

/** Shows what the refill will do before anything changes. */
@Composable
internal fun RefuelDialog(adjustment: FuelAdjustment, tankCapacityL: Double, asksTank: Boolean, actions: RefuelActions, onDismiss: () -> Unit) {
    var typed by rememberSaveable { mutableStateOf("") }
    var full by rememberSaveable { mutableStateOf(true) }
    var tank by rememberSaveable { mutableStateOf(adjustment.tank) }
    val liters = parseLiters(typed)
    val refill = adjustment.check(liters, full, tankCapacityL)
    val refused = refill in REFUSALS
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = AppColors.SurfaceHigh,
        title = {
            DialogSystemBars()
            Text(text(R.string.msg_abasteci), color = AppColors.Text)
        },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(
                    value = typed, onValueChange = { typed = it }, label = { Text(text(R.string.msg_litros_colocados)) },
                    isError = typed.isNotBlank() && (refill == Refill.InvalidLiters || refill == Refill.OverTank),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal), singleLine = true, modifier = Modifier.fillMaxWidth(),
                )
                FullSwitch(full) { full = it }
                if (asksTank) TankChoice(tank) { tank = it }
                if (full) adjustment.sinceFull?.let {
                    Note(text(R.string.msg_o_app_acompanhou_value_km, it.distanceKm.formatPt(0), (it.estimatedL * adjustment.factor).formatPt(1)))
                }
                if (typed.isNotBlank() || !refused) {
                    Text(outcome(refill, adjustment, tankCapacityL, actions.averageAfter(adjustment.apply(refill, tank)), actions.averageAfter(adjustment)),
                        color = if (refused) AppColors.Warning else AppColors.Text, fontSize = 14.sp)
                }
                if (full && adjustment.sinceFull != null) {
                    TextButton(onClick = { actions.onMarkFull(tank); onDismiss() }) { Text(text(R.string.msg_so_marcar_tanque_cheio), color = AppColors.Accent) }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = { actions.onRefill(liters, full, tank); onDismiss() }, enabled = !refused) {
                Text(text(if (refill is Refill.Adjust) R.string.msg_ajustar else R.string.msg_salvar), color = if (refused) AppColors.Muted else AppColors.Accent)
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(text(R.string.msg_cancelar), color = AppColors.Muted) } },
    )
}

@Composable
private fun FullSwitch(checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(
        Modifier.fillMaxWidth().toggleable(checked, role = Role.Switch, onValueChange = onChange),
        horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(text(R.string.msg_enchi_o_tanque), color = AppColors.Text, fontSize = 15.sp)
        Switch(checked, onCheckedChange = null, colors = SwitchDefaults.colors(checkedTrackColor = AppColors.Accent, checkedThumbColor = AppColors.Background))
    }
}

private val REFUSALS = setOf(Refill.InvalidLiters, Refill.OverTank, Refill.TooShort, Refill.OutOfRange)

/** Blank is null; anything that is not a number becomes NaN, which the check refuses. */
internal fun parseLiters(typed: String): Double? =
    if (typed.isBlank()) null else typed.trim().replace(',', '.').toDoubleOrNull() ?: Double.NaN

internal fun outcome(refill: Refill, adjustment: FuelAdjustment, tankCapacityL: Double, averageAfter: Double?, averageNow: Double?): String = when (refill) {
    Refill.InvalidLiters -> text(R.string.msg_informe_os_litros)
    Refill.OverTank -> text(R.string.msg_nao_cabe_no_tanque, tankCapacityL.formatPt(0))
    Refill.TooShort -> text(R.string.msg_ainda_e_pouco_para_ajustar, FuelAdjustment.MIN_KM.formatPt(0), FuelAdjustment.MIN_LITERS.formatPt(0))
    Refill.OutOfRange -> text(R.string.msg_diferenca_grande_demais)
    Refill.Start -> text(R.string.msg_a_conta_comeca_agora)
    is Refill.Partial -> text(if (adjustment.sinceFull == null) R.string.msg_o_ajuste_comeca_no_primeiro_tanque_cheio else R.string.msg_os_litros_entram_na_conta)
    is Refill.Adjust -> listOfNotNull(
        text(R.string.msg_o_ajuste_do_consumo_passa_a_value, signedPercent(refill.factor)),
        if (averageNow != null && averageAfter != null) text(R.string.msg_a_media_vai_de_value_para_value, averageNow.formatPt(1), averageAfter.formatPt(1)) else null,
    ).joinToString(" ")
}
