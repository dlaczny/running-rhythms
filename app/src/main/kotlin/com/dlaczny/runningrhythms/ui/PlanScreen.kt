package com.dlaczny.runningrhythms.ui

import androidx.compose.ui.res.stringResource
import com.dlaczny.runningrhythms.R

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.DateRangePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberDateRangePickerState
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.dlaczny.runningrhythms.domain.Dates
import com.dlaczny.runningrhythms.domain.Durations
import com.dlaczny.runningrhythms.domain.IsoDate
import com.dlaczny.runningrhythms.domain.Plan
import com.dlaczny.runningrhythms.domain.WorkoutType

/** The whole plan: phases, weekly kilometres and each week's workouts at a glance. */
@Composable
fun PlanScreen(plan: Plan?, model: AppModel, onWeek: (IsoDate) -> Unit, onEdit: () -> Unit, onNew: () -> Unit, onIllness: (Int) -> Unit = {}, onEndIllness: (String) -> Unit = {}, onTimeOff: (com.dlaczny.runningrhythms.domain.TimeOff, Boolean) -> Unit = { _, _ -> }) {
    if (plan == null) { NoPlan(onNew); return }
    val today = Dates.today()
    val goal = plan.profile.races.maxByOrNull { it.date }
    val current = plan.weeks.lastOrNull { it.start <= today }
    Screen(
        header = {
            goal?.let { Text("${it.name ?: raceLabel(it.distance)} · ${fmtDotYear(it.date)}", fontSize = 13.sp, color = C.Muted) }
            H1(stringResource(R.string.tab_plan), 26.sp)
        },
        actions = {
            Box(Modifier.height(44.dp).clip(RoundedCornerShape(12.dp)).background(C.Card).clickable(onClick = onEdit).padding(horizontal = 14.dp), contentAlignment = Alignment.Center) {
                Text(stringResource(R.string.plan_adjust), fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = C.Lime)
            }
        },
    ) {
        RrCard(color = C.Card2) {
            Text(current?.let { stringResource(R.string.plan_week_of, it.index + 1, plan.weeks.size, phaseLabel(it.phase)) } ?: stringResource(R.string.plan_starts, fmtDayDot(plan.weeks.first().start)), style = Display, fontSize = 20.sp, color = C.Text)
            goal?.let { g ->
                Text(
                    raceLabel(g.distance) + " · " + (g.goalTimeSec?.let { stringResource(R.string.plan_goal_pace, Durations.formatDuration(it), fmtPaceSec(it / (g.distance.metres / 1000.0))) } ?: stringResource(R.string.plan_no_goal)),
                    fontSize = 14.sp, color = C.Muted,
                )
            }
            val past = plan.workouts.filter { it.date < today }
            if (past.isNotEmpty()) Muted(stringResource(R.string.plan_done, past.count { it.completedActivityId != null }, past.size))
        }
        IllnessCard(plan, today, onIllness, onEndIllness)
        TimeOffCard(plan, today, onTimeOff)
        PlanBars(plan, current?.index)
        plan.profile.races.sortedBy { it.date }.filter { it != goal }.forEach { r ->
            Muted(stringResource(R.string.plan_on_the_way, r.name ?: raceLabel(r.distance), fmtDotYear(r.date)))
        }
        Label(stringResource(R.string.plan_weeks))
        plan.weeks.forEach { w ->
            val done = w.start < Dates.mondayOf(today)
            val now = w == current && !done
            val ws = plan.workouts.filter { Dates.mondayOf(it.date) == w.start }
            Row(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(if (now) C.Card2 else C.Card).clickable { onWeek(w.start) }.padding(14.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                Column(Modifier.width(40.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(stringResource(R.string.plan_week_abbr), fontSize = 11.sp, color = C.Muted)
                    Text("${w.index + 1}", style = Display, fontSize = 20.sp, color = if (done) C.Muted else C.Text)
                }
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    val tag = listOfNotNull(phaseLabel(w.phase), if (w.deload) stringResource(R.string.plan_tag_deload) else null, if (done) stringResource(R.string.plan_tag_done) else if (now) stringResource(R.string.plan_tag_now) else null)
                    Row {
                        Text(tag.joinToString(" · "), fontSize = 14.sp, color = if (done) C.Muted else C.Text, modifier = Modifier.weight(1f))
                        Text("${fmtNum(w.targetKm)} km", fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = if (done) C.Muted else C.Text)
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        ws.forEach { x ->
                            val c = when {
                                x.completedActivityId != null -> typeColor(x.type)
                                done || x.skipped != null -> C.Dim
                                else -> typeColor(x.type)
                            }
                            Box(Modifier.weight(if (x.type == WorkoutType.LONG) 2f else 1f).height(6.dp).clip(RoundedCornerShape(3.dp)).background(c))
                        }
                        repeat((7 - ws.size).coerceAtLeast(0)) { Box(Modifier.weight(1f)) }
                    }
                }
            }
        }
        ExportCard(model, enabled = true)
        SecondaryButton(stringResource(R.string.plan_new), onNew, height = 48.dp)
    }
}

/** "Not feeling well": the runner reports illness (three levels) or ends it; the plan eases and rebuilds. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun IllnessCard(plan: Plan, today: IsoDate, onIllness: (Int) -> Unit, onEnd: (String) -> Unit) {
    var sheet by rememberSaveable { mutableStateOf(false) }
    val active = plan.recovery.orEmpty().firstOrNull { it.end >= today }
    RrCard {
        if (active != null) {
            Text(stringResource(R.string.ill_active, active.severity, fmtDayDot(active.end)), fontSize = 14.sp, color = C.Text)
            SecondaryButton(stringResource(R.string.ill_end), { onEnd(active.id) }, height = 48.dp)
        } else {
            SecondaryButton(stringResource(R.string.ill_button), { sheet = true }, height = 48.dp)
        }
    }
    if (sheet) {
        ModalBottomSheet(onDismissRequest = { sheet = false }, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true), containerColor = C.Card) {
            Column(Modifier.padding(horizontal = 20.dp).padding(bottom = 20.dp).navigationBarsPadding(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(stringResource(R.string.ill_title), fontSize = 17.sp, fontWeight = FontWeight.SemiBold, color = C.Text)
                Muted(stringResource(R.string.ill_hint))
                SecondaryButton(stringResource(R.string.ill_l1), { sheet = false; onIllness(1) }, height = 52.dp)
                SecondaryButton(stringResource(R.string.ill_l2), { sheet = false; onIllness(2) }, height = 52.dp)
                SecondaryButton(stringResource(R.string.ill_l3), { sheet = false; onIllness(3) }, height = 52.dp)
            }
        }
    }
}

private fun millisToIso(ms: Long): IsoDate = java.time.Instant.ofEpochMilli(ms).atZone(java.time.ZoneOffset.UTC).toLocalDate().toString()

/** Time off (holiday): pick dates, remove again. The plan is rebuilt from today; the week after a week or more off is a gentle return. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun TimeOffCard(plan: Plan, today: IsoDate, onChange: (com.dlaczny.runningrhythms.domain.TimeOff, Boolean) -> Unit) {
    var picking by rememberSaveable { mutableStateOf(false) }
    val offs = plan.profile.timeOff.orEmpty().filter { it.to >= today }
    RrCard {
        offs.forEach { o ->
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(R.string.off_range, fmtDotYear(o.from), fmtDotYear(o.to)), fontSize = 14.sp, color = C.Text, modifier = Modifier.weight(1f))
                TextButton(onClick = { onChange(o, true) }) { Text(stringResource(R.string.off_remove), color = C.Muted) }
            }
        }
        if (offs.isEmpty()) Muted(stringResource(R.string.off_hint))
        SecondaryButton(stringResource(R.string.off_add), { picking = true }, height = 48.dp)
    }
    if (picking) {
        val state = rememberDateRangePickerState()
        DatePickerDialog(
            onDismissRequest = { picking = false },
            confirmButton = {
                TextButton(
                    enabled = state.selectedStartDateMillis != null,
                    onClick = {
                        val from = millisToIso(state.selectedStartDateMillis ?: return@TextButton)
                        val to = state.selectedEndDateMillis?.let { millisToIso(it) } ?: from
                        picking = false
                        if (to >= today) onChange(com.dlaczny.runningrhythms.domain.TimeOff(java.util.UUID.randomUUID().toString(), maxOf(from, today), to), false)
                    },
                ) { Text(stringResource(R.string.off_save), color = C.Lime) }
            },
            dismissButton = { TextButton(onClick = { picking = false }) { Text(stringResource(R.string.common_cancel), color = C.Muted) } },
        ) { DateRangePicker(state, modifier = Modifier.height(480.dp)) }
    }
}
