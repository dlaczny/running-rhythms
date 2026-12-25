package com.dlaczny.runningrhythms.ui

import androidx.compose.ui.res.stringResource
import androidx.compose.ui.res.stringArrayResource
import com.dlaczny.runningrhythms.R

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.dlaczny.runningrhythms.domain.Alternatives
import com.dlaczny.runningrhythms.domain.Dates
import com.dlaczny.runningrhythms.domain.IsoDate
import com.dlaczny.runningrhythms.domain.Plan
import com.dlaczny.runningrhythms.domain.Workout

/** The plan week by week (or a month at a glance), with moving and skipping workouts. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CalendarScreen(plan: Plan?, model: AppModel, busy: String?, startWeek: IsoDate?, onOpen: (Workout) -> Unit, onNewPlan: () -> Unit, onSupport: (com.dlaczny.runningrhythms.domain.SupportSession) -> Unit = {}) {
    if (plan == null) { NoPlan(onNewPlan); return }
    val today = Dates.today()
    val first = plan.weeks.first().start
    val last = plan.weeks.last().start
    var monday by rememberSaveable(startWeek) { mutableStateOf((startWeek ?: Dates.mondayOf(today)).coerceIn(first, last)) }
    var month by rememberSaveable { mutableStateOf(false) }
    var sheet by rememberSaveable { mutableStateOf<String?>(null) }
    var swapFor by rememberSaveable { mutableStateOf<String?>(null) }

    Screen(header = { H1(stringResource(R.string.tab_calendar), 26.sp) }) {
        Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(C.Card).padding(4.dp)) {
            listOf(false to stringResource(R.string.cal_week), true to stringResource(R.string.cal_month)).forEach { (m, t) ->
                Box(
                    Modifier.weight(1f).height(36.dp).clip(RoundedCornerShape(10.dp)).background(if (month == m) C.Line else C.Card).clickable { month = m },
                    contentAlignment = Alignment.Center,
                ) { Text(t, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = if (month == m) C.Text else C.Muted) }
            }
        }
        if (month) MonthGrid(plan, monday, today) { monday = Dates.mondayOf(it).coerceIn(first, last); month = false }
        else {
            val week = plan.weeks.firstOrNull { it.start == monday }
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                IconButton(stringResource(R.string.cal_prev_week), { if (monday > first) monday = Dates.addDays(monday, -7) }) { Chevron(left = true, color = if (monday > first) C.Text else C.Dim) }
                Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(week?.let { stringResource(R.string.cal_week_title, it.index + 1, phaseLabel(it.phase)) + if (it.deload) " " + stringResource(R.string.cal_lighter) else "" } ?: "", fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = C.Text)
                    Text(fmtWeekRange(monday) + (week?.let { " · ${fmtNum(it.targetKm)} km" } ?: ""), fontSize = 13.sp, color = C.Muted)
                }
                IconButton(stringResource(R.string.cal_next_week), { if (monday < last) monday = Dates.addDays(monday, 7) }) { Chevron(color = if (monday < last) C.Text else C.Dim) }
            }
            (0..6).forEach { i ->
                val date = Dates.addDays(monday, i)
                val ws = plan.workouts.filter { it.date == date }
                if (ws.isEmpty()) DayRow(date, today, null) {}
                ws.forEach { w -> DayRow(date, today, w) { sheet = w.id } }
                plan.supportSessions.orEmpty().filter { it.date == date }.forEach { s -> SupportCard(s, plan, Modifier.padding(start = 46.dp), compact = true) { onSupport(s) } }
            }
            Muted(stringResource(R.string.cal_hint))
        }
    }

    plan.workouts.firstOrNull { it.id == swapFor }?.let { SwapSheet(it, plan, model, busy) { swapFor = null } }
    val w = sheet?.let { id -> plan.workouts.firstOrNull { it.id == id } }
    if (w != null) {
        var moving by rememberSaveable(w.id) { mutableStateOf(false) }
        ModalBottomSheet(onDismissRequest = { sheet = null }, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true), containerColor = C.Card) {
            Column(Modifier.padding(horizontal = 20.dp).padding(bottom = 20.dp).navigationBarsPadding(), verticalArrangement = Gap) {
                Text("${w.title} · ${DAY_LONG[Dates.weekday(w.date)]}", fontSize = 17.sp, fontWeight = FontWeight.SemiBold, color = C.Text)
                PrimaryButton(stringResource(R.string.cal_open), { sheet = null; onOpen(w) })
                if (w.completedActivityId == null) {
                    if (!moving) SecondaryButton(stringResource(R.string.cal_move), { moving = true }, height = 48.dp)
                    else {
                        Label(stringResource(R.string.cal_which_day))
                        val wkMonday = Dates.mondayOf(w.date)
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            (0..6).forEach { i ->
                                val d = Dates.addDays(wkMonday, i)
                                val ok = d >= today && d != w.date
                                DayToggle(DAY_TAG[i], d == w.date, { if (ok && busy == null) { model.moveWorkout(w, d); sheet = null } }, Modifier.weight(1f))
                            }
                        }
                    }
                    if (canSwap(w) && w.skipped == null) {
                        SecondaryButton(
                            if (Alternatives.isLongRun(w, plan.profile.longRunDay)) stringResource(R.string.cal_shorten) else stringResource(R.string.cal_replace),
                            { swapFor = w.id; sheet = null }, height = 48.dp,
                        )
                    }
                    SecondaryButton(if (w.skipped != null) stringResource(R.string.cal_restore) else stringResource(R.string.cal_skip), { model.setSkipped(w, w.skipped == null); sheet = null }, height = 48.dp)
                }
            }
        }
    }
}

@Composable
private fun DayRow(date: IsoDate, today: IsoDate, w: Workout?, onClick: () -> Unit) {
    val isToday = date == today
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp))
            .background(if (isToday) C.Card2 else if (w == null) C.Bg else C.Card)
            .then(if (w != null) Modifier.clickable(onClick = onClick) else Modifier)
            .padding(horizontal = 12.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Column(Modifier.width(34.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Text(DAY_TAG[Dates.weekday(date)], fontSize = 12.sp, color = if (isToday) C.Lime else C.Muted)
            Text("${Dates.parse(date).dayOfMonth}", style = Display, fontSize = 18.sp, color = C.Text)
        }
        Box(Modifier.width(4.dp).height(36.dp).clip(RoundedCornerShape(2.dp)).background(w?.let { if (it.skipped != null) C.Dim else typeColor(it.type) } ?: C.Line))
        Column(Modifier.weight(1f)) {
            Text(w?.title ?: stringResource(R.string.cal_rest), fontSize = 15.sp, fontWeight = if (w != null) FontWeight.SemiBold else FontWeight.Normal,
                color = if (w == null || w.skipped != null) C.Muted else C.Text, maxLines = 1, overflow = TextOverflow.Ellipsis)
            w?.let { Text(listOfNotNull(fmtKm(it.plannedKm), mainPace(it)).joinToString(" · "), fontSize = 13.sp, color = C.Muted) }
        }
        when {
            w == null -> if (isToday) Text(stringResource(R.string.tab_today), fontSize = 12.sp, color = C.Lime)
            w.completedActivityId != null -> Badge("✓")
            w.skipped != null -> Text(stringResource(R.string.badge_skipped), fontSize = 12.sp, color = C.Muted)
            isToday -> Text(stringResource(R.string.tab_today), fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = C.Lime)
            w.garmin != null -> Text("⌚", fontSize = 14.sp, color = C.Lime)
        }
    }
}

@Composable
private fun MonthGrid(plan: Plan, around: IsoDate, today: IsoDate, onPick: (IsoDate) -> Unit) {
    var anchor by rememberSaveable { mutableStateOf(around.take(8) + "01") }
    val firstDay = anchor
    val monthStart = Dates.mondayOf(firstDay)
    val y = Dates.parse(firstDay)
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        IconButton(stringResource(R.string.cal_prev_month), { anchor = y.minusMonths(1).toString() }) { Chevron(left = true) }
        Text(stringArrayResource(R.array.months_full)[y.monthValue - 1] + " ${y.year}",
            fontSize = 16.sp, fontWeight = FontWeight.SemiBold, color = C.Text, textAlign = TextAlign.Center, modifier = Modifier.weight(1f))
        IconButton(stringResource(R.string.cal_next_month), { anchor = y.plusMonths(1).toString() }) { Chevron() }
    }
    Row { DAY_TAG.forEach { Text(it, fontSize = 12.sp, color = C.Muted, textAlign = TextAlign.Center, modifier = Modifier.weight(1f)) } }
    var day = monthStart
    repeat(6) {
        if (it > 0 && Dates.parse(day).monthValue != y.monthValue) return@repeat
        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            repeat(7) {
                val d = day
                val inMonth = Dates.parse(d).monthValue == y.monthValue
                val ws = plan.workouts.filter { w -> w.date == d }
                Column(
                    Modifier.weight(1f).height(52.dp).clip(RoundedCornerShape(10.dp)).background(if (d == today) C.Card2 else if (inMonth) C.Card else C.Bg)
                        .clickable { onPick(d) }.padding(top = 6.dp),
                    horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Text("${Dates.parse(d).dayOfMonth}", fontSize = 13.sp, color = if (!inMonth) C.Dim else if (d == today) C.Lime else C.Text)
                    Row(horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                        ws.firstOrNull()?.let { w -> Dot(if (w.completedActivityId != null) typeColor(w.type) else if (w.skipped != null) C.Dim else typeColor(w.type).copy(alpha = 0.5f), 8.dp) }
                        plan.supportSessions.orEmpty().firstOrNull { it.date == d }?.let { Dot(C.Blue.copy(alpha = if (it.done) 1f else 0.5f), 8.dp) }
                    }
                }
                day = Dates.addDays(day, 1)
            }
        }
    }
}

@Composable
fun NoPlan(onNewPlan: () -> Unit) {
    Screen(title = stringResource(R.string.cal_no_plan)) {
        Muted(stringResource(R.string.cal_no_plan_hint))
        PrimaryButton(stringResource(R.string.cal_make_plan), onNewPlan)
    }
}
