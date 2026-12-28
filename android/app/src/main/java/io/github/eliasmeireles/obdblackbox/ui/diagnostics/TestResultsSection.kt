package io.github.eliasmeireles.obdblackbox.ui.diagnostics

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.eliasmeireles.obdblackbox.R
import io.github.eliasmeireles.obdblackbox.data.elm.DiagnosticSnapshot
import io.github.eliasmeireles.obdblackbox.data.elm.TestResult
import io.github.eliasmeireles.obdblackbox.i18n.text
import io.github.eliasmeireles.obdblackbox.ui.theme.AppColors

/** Nothing when the results were not read, as after an event or after clearing. */
internal fun LazyListScope.testResultRows(snapshot: DiagnosticSnapshot) {
    val results = snapshot.testResults ?: return
    item { SectionTitle(text(R.string.test_result_title)) }
    if (results.isEmpty() && snapshot.testResultsOmitted == 0) item { ValueRow(text(R.string.test_result_none), "", "") }
    results.forEach { result -> item { TestResultRow(result) } }
    if (snapshot.testResultsOmitted > 0) item { ValueRow(text(R.string.test_result_omitted, "${snapshot.testResultsOmitted}"), "", "") }
}

@Composable
private fun TestResultRow(result: TestResult) {
    val color = when (result.passed) { true -> AppColors.Good; false -> AppColors.Critical; null -> AppColors.Muted }
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).background(AppColors.Surface).padding(horizontal = 12.dp, vertical = 10.dp)) {
        Row {
            Text(TestResultText.monitor(result.monitor), color = AppColors.Text, fontSize = 15.sp, modifier = Modifier.weight(1f))
            Text(TestResultText.outcome(result), color = color, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(start = 12.dp))
        }
        Text(TestResultText.test(result), color = AppColors.Muted, fontSize = 13.sp)
        Text(TestResultText.reading(result), color = AppColors.Muted, fontSize = 13.sp)
    }
}
