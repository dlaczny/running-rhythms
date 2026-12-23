package com.dlaczny.runningrhythms.ui

import android.content.Context
import android.widget.Toast
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.runtime.Composable
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.dlaczny.runningrhythms.R
import com.dlaczny.runningrhythms.domain.Dates
import com.dlaczny.runningrhythms.pdf.PlanPdf
import kotlinx.coroutines.launch

/** Two buttons that make the plan into a PDF and open the share sheet (save to Drive, print, send). */
@Composable
fun ExportCard(model: AppModel, enabled: Boolean) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    fun export(from: String?) = scope.launch {
        val bytes = runCatching { model.planPdf(from) }.getOrNull()
        if (bytes == null) Toast.makeText(context, context.getString(R.string.plan_export_fail), Toast.LENGTH_SHORT).show()
        else context.startActivity(PlanPdf.shareIntent(context, bytes))
    }
    Label(stringResource(R.string.plan_export_label))
    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        SecondaryButton(stringResource(R.string.plan_export_week), { export(Dates.mondayOf(Dates.today())) }, Modifier.weight(1f), enabled = enabled, height = 48.dp)
        SecondaryButton(stringResource(R.string.plan_export_all), { export(null) }, Modifier.weight(1f), enabled = enabled, height = 48.dp)
    }
}
