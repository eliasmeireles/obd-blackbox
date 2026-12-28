package io.github.eliasmeireles.obdblackbox.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.eliasmeireles.obdblackbox.R
import io.github.eliasmeireles.obdblackbox.i18n.text
import io.github.eliasmeireles.obdblackbox.ui.theme.AppColors

/** Shown while the monitoring is stopped, with the way to turn it back on. */
@Composable
fun StoppedBanner(onStart: () -> Unit) {
    val shape = RoundedCornerShape(10.dp)
    Row(
        Modifier.fillMaxWidth().clip(shape).background(AppColors.Surface).border(1.dp, AppColors.Line, shape)
            .padding(horizontal = 12.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(text(R.string.monitor_stopped), color = AppColors.Text, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
            Text(text(R.string.monitor_stopped_detail), color = AppColors.Muted, fontSize = 13.sp)
        }
        TabChip(text(R.string.monitor_turn_on), selected = true, onClick = onStart)
    }
}
