package io.github.eliasmeireles.obdblackbox.ui.diagnostics

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.eliasmeireles.obdblackbox.R
import io.github.eliasmeireles.obdblackbox.domain.Signal
import io.github.eliasmeireles.obdblackbox.domain.format.formatPt
import io.github.eliasmeireles.obdblackbox.domain.fuel.FuelAdjustment
import io.github.eliasmeireles.obdblackbox.domain.fuel.FuelBasis
import io.github.eliasmeireles.obdblackbox.domain.fuel.FuelType
import io.github.eliasmeireles.obdblackbox.domain.fuel.TankFuel
import io.github.eliasmeireles.obdblackbox.i18n.text
import io.github.eliasmeireles.obdblackbox.session.DashboardState
import io.github.eliasmeireles.obdblackbox.ui.theme.AppColors
import kotlin.math.roundToInt

data class RefuelActions(
    val onRefill: (liters: Double?, full: Boolean, tank: TankFuel) -> Unit,
    val onMarkFull: (TankFuel) -> Unit,
    val onTank: (TankFuel) -> Unit,
    val onUndo: () -> Unit,
    /** Average km/l the car would show after a change; null while it is still learning. */
    val averageAfter: (FuelAdjustment) -> Double?,
)

internal fun LazyListScope.refuelSection(settings: VehicleSettings, state: DashboardState) {
    item { SectionTitle(text(R.string.msg_abastecimento)) }
    item { RefuelCard(settings, state) }
}

@Composable
private fun RefuelCard(settings: VehicleSettings, state: DashboardState) {
    val adjustment = state.fuelAdjustment
    val actions = settings.refuel
    val ethanol = state.snapshot?.get(Signal.ETHANOL)
    val asksTank = settings.profile.fuel == FuelType.FLEX && ethanol == null
    var open by rememberSaveable { mutableStateOf(false) }
    SettingCard(title = null) {
        if (asksTank) TankChoice(adjustment.tank, actions.onTank)
        if (ethanol != null) Note(text(R.string.msg_o_carro_informa_value_de_etanol, ethanol.formatPt(0)))
        if (state.fuelBasis == FuelBasis.MEASURED) {
            Note(text(R.string.msg_o_carro_informa_o_consumo_nao_precisa_de_ajuste))
            return@SettingCard
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(text(R.string.msg_ajuste_do_consumo), color = AppColors.Text, fontSize = 15.sp)
            Text(
                if (adjustment.adjusted) signedPercent(adjustment.factor) else text(R.string.msg_nenhum),
                color = AppColors.Text, fontSize = 15.sp, fontWeight = FontWeight.SemiBold,
            )
        }
        val usage = adjustment.sinceFull
        Note(
            if (usage == null) text(R.string.msg_encha_o_tanque_e_toque_em_abasteci)
            else text(R.string.msg_desde_o_ultimo_tanque_cheio, usage.distanceKm.formatPt(0), (usage.estimatedL * adjustment.factor).formatPt(1)),
        )
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = { open = true }, shape = RoundedCornerShape(10.dp)) {
                Text(text(R.string.msg_abasteci), color = AppColors.Accent)
            }
            if (adjustment.previous != null) {
                TextButton(onClick = actions.onUndo) { Text(text(R.string.msg_desfazer_o_ultimo), color = AppColors.Muted) }
            }
        }
    }
    if (open) RefuelDialog(adjustment, settings.profile.tankCapacityL, asksTank, actions, onDismiss = { open = false })
}

@Composable
internal fun TankChoice(selected: TankFuel, onSelect: (TankFuel) -> Unit) {
    Text(text(R.string.msg_o_que_esta_no_tanque_agora), color = AppColors.Text, fontSize = 14.sp)
    ChoiceChips(TankFuel.entries, selected, { it.label }, onSelect)
}

@Composable
internal fun Note(value: String) = Text(value, color = AppColors.Muted, fontSize = 13.sp)

/** 1.12 as "+12%". */
internal fun signedPercent(factor: Double): String {
    val percent = ((factor - 1) * 100).roundToInt()
    return (if (percent > 0) "+" else "") + percent + "%"
}
