package com.dlaczny.runningrhythms.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.dlaczny.runningrhythms.R
import com.dlaczny.runningrhythms.Txt
import com.dlaczny.runningrhythms.domain.Activity
import com.dlaczny.runningrhythms.domain.Dates
import com.dlaczny.runningrhythms.domain.Shoe
import com.dlaczny.runningrhythms.domain.ShoeForecast
import com.dlaczny.runningrhythms.domain.ShoeRecommendation
import java.util.UUID

/**
 * The runner's shoes with mileage. The runner can add, edit, retire and assign shoes by hand; the
 * advice on which pair suits which run is set only by the AI through the host server.
 */
@Composable
fun ShoesScreen(model: AppModel, onBack: () -> Unit) {
    BackHandler(onBack = onBack)
    val data by model.shoes.collectAsState()
    val activities by model.activities.collectAsState()
    val plan by model.plan.collectAsState()
    var editing by remember { mutableStateOf<Shoe?>(null) }
    var picking by remember { mutableStateOf<Activity?>(null) }
    val unassigned = activities.filter { it.id.toString() !in data.runShoes }.take(10)
    Screen(title = stringResource(R.string.shoes_title), onBack = onBack) {
        Muted(stringResource(if (data.shoes.isEmpty()) R.string.shoes_empty else R.string.shoes_intro))
        data.shoes.sortedBy { it.retired }.forEach { s ->
            ShoeCard(s, data.km(s, activities), data.recommendations.firstOrNull { it.shoeId == s.id }, data.forecast(s, activities, plan, Dates.today())) { editing = s }
        }
        SecondaryButton(stringResource(R.string.shoes_add), { editing = Shoe(UUID.randomUUID().toString(), "") })
        if (data.shoes.any { !it.retired } && unassigned.isNotEmpty()) {
            Label(stringResource(R.string.shoes_unassigned))
            ListCard(unassigned.map { a -> { ListRow(a.name, a.date + " · " + fmtKm(a.distanceM / 1000.0), onClick = { picking = a }) } })
        }
    }
    editing?.let { s ->
        ShoeDialog(s, isNew = data.shoes.none { it.id == s.id }, onDismiss = { editing = null },
            onSave = { model.saveShoe(it); editing = null }, onDelete = { model.deleteShoe(s.id); editing = null })
    }
    picking?.let { a ->
        AlertDialog(
            onDismissRequest = { picking = null }, containerColor = C.Card2,
            title = { Text(stringResource(R.string.shoes_pick), color = C.Text) },
            text = { Column { data.shoes.filter { !it.retired }.forEach { s -> TextButton(onClick = { model.setRunShoe(a.id, s.id); picking = null }) { Text(s.name, color = C.Lime) } } } },
            confirmButton = {},
            dismissButton = { TextButton(onClick = { picking = null }) { Text(stringResource(R.string.common_cancel), color = C.Muted) } },
        )
    }
}

@Composable
private fun ShoeDialog(shoe: Shoe, isNew: Boolean, onDismiss: () -> Unit, onSave: (Shoe) -> Unit, onDelete: () -> Unit) {
    var name by remember { mutableStateOf(shoe.name) }
    var brand by remember { mutableStateOf(shoe.brand.orEmpty()) }
    val startShown = if (shoe.startKm > 0) fmtNum(shoe.startKm) else ""
    var start by remember { mutableStateOf(startShown) }
    var limit by remember { mutableStateOf(shoe.retireAtKm?.let { fmtNum(it) }.orEmpty()) }
    var notes by remember { mutableStateOf(shoe.notes.orEmpty()) }
    var retired by remember { mutableStateOf(shoe.retired) }
    fun num(s: String) = s.replace(',', '.').toDoubleOrNull()?.takeIf { it >= 0 }
    AlertDialog(
        onDismissRequest = onDismiss, containerColor = C.Card2,
        title = { Text(stringResource(if (isNew) R.string.shoes_add else R.string.shoes_edit), color = C.Text) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                TextBox(stringResource(R.string.shoes_name), name, { name = it }, KeyboardType.Text)
                TextBox(stringResource(R.string.shoes_brand), brand, { brand = it }, KeyboardType.Text)
                TextBox(stringResource(R.string.shoes_start_km), start, { start = it }, KeyboardType.Decimal)
                TextBox(stringResource(R.string.shoes_limit_km), limit, { limit = it }, KeyboardType.Decimal)
                TextBox(stringResource(R.string.shoes_notes), notes, { notes = it }, KeyboardType.Text)
                if (!isNew) Row(Modifier.fillMaxWidth().clickable { retired = !retired }.padding(vertical = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(if (retired) "☑" else "☐", color = C.Lime)
                    Text(stringResource(R.string.shoes_retired), color = C.Text)
                }
            }
        },
        confirmButton = {
            TextButton(enabled = name.isNotBlank(), onClick = {
                // Fields show one decimal: an untouched one keeps the exact value.
                val startKm = if (start == startShown) shoe.startKm else num(start) ?: 0.0
                onSave(shoe.copy(name = name.trim(), brand = brand.trim().ifEmpty { null }, notes = notes.trim().ifEmpty { null }, startKm = startKm, retireAtKm = num(limit)?.takeIf { it > 0 }, retired = retired))
            }) { Text(stringResource(R.string.shoes_save), color = C.Lime) }
        },
        dismissButton = {
            Row {
                TextButton(onClick = onDismiss) { Text(stringResource(R.string.common_cancel), color = C.Muted) }
                if (!isNew) TextButton(onClick = onDelete) { Text(stringResource(R.string.shoes_delete), color = C.Red) }
            }
        },
    )
}

@Composable
private fun TextBox(label: String, value: String, onChange: (String) -> Unit, type: KeyboardType) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Label(label)
        BasicTextField(
            value, onChange, singleLine = true,
            textStyle = TextStyle(color = C.Text, fontSize = 16.sp),
            cursorBrush = SolidColor(C.Lime),
            keyboardOptions = KeyboardOptions(keyboardType = type),
            modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(C.Bg).border(1.dp, C.Line, RoundedCornerShape(12.dp)).padding(12.dp),
        )
    }
}

/** When the shoe is due for replacement, in one sentence; also used by the notification. */
fun shoeForecastText(f: ShoeForecast): String = when {
    f.worn -> Txt.s(R.string.shoes_fc_worn)
    f.replaceDate != null -> Txt.s(R.string.shoes_fc_date, fmtDotYear(f.replaceDate!!))
    f.plannedKm > 0 && f.planEnd != null -> Txt.s(R.string.shoes_fc_beyond, fmtDotYear(f.planEnd!!), fmtKm(Math.round(f.kmLeft - f.plannedKm).toDouble()))
    else -> Txt.s(R.string.shoes_fc_none)
}

@Composable
private fun ShoeCard(s: Shoe, km: Double, rec: ShoeRecommendation?, forecast: ShoeForecast?, onClick: () -> Unit) {
    RrCard(onClick = onClick) {
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Column(Modifier.weight(1f)) {
                    Text(s.name, fontSize = 17.sp, fontWeight = FontWeight.SemiBold, color = C.Text)
                    s.brand?.let { Text(it, fontSize = 13.sp, color = C.Muted) }
                }
                if (s.retired) Badge(stringResource(R.string.shoes_retired), fg = C.Muted, bg = C.Card2)
            }
            val limit = s.retireAtKm
            Text(
                if (limit != null) stringResource(R.string.shoes_km_of, fmtKm(km), fmtKm(limit)) else stringResource(R.string.shoes_km, fmtKm(km)),
                fontSize = 15.sp, color = C.Text,
            )
            if (limit != null && limit > 0) ProgressBar((km / limit).coerceIn(0.0, 1.0).toFloat(), Modifier.fillMaxWidth(), color = if (km >= limit) C.Red else C.Lime)
            forecast?.let {
                Body(shoeForecastText(it), size = 14.sp)
                if (it.unrecordedKm >= 0.05) Muted(stringResource(R.string.shoes_fc_unrecorded, fmtKm(it.unrecordedKm)))
            }
            rec?.let {
                val types = if (it.types.isEmpty()) stringResource(R.string.shoes_all_runs) else it.types.joinToString(", ") { t -> typeLabel(t) }
                Label(stringResource(R.string.shoes_for, types), color = C.Lime)
                Body(it.reason, size = 14.sp)
            }
            s.notes?.let { Muted(it) }
        }
    }
}
