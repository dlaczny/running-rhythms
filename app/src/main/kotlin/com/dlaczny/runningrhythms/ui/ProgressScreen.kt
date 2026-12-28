package com.dlaczny.runningrhythms.ui

import androidx.compose.ui.res.stringResource
import com.dlaczny.runningrhythms.R

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.dlaczny.runningrhythms.domain.Activity
import com.dlaczny.runningrhythms.domain.Dates
import com.dlaczny.runningrhythms.domain.Durations
import com.dlaczny.runningrhythms.domain.Estimates
import com.dlaczny.runningrhythms.domain.Fitness
import com.dlaczny.runningrhythms.domain.Plan
import com.dlaczny.runningrhythms.domain.RaceDistance
import com.dlaczny.runningrhythms.domain.Workout

/** How training goes: kilometres planned and done, predictions and best times, recent runs. */
@Composable
fun ProgressScreen(plan: Plan?, activities: List<Activity>, athlete: com.dlaczny.runningrhythms.domain.Athlete?, onOpen: (Workout) -> Unit, onWeekly: () -> Unit = {}, raceOffer: @Composable () -> Unit = {}, onReplanFromActual: (Double) -> Unit = {}, insights: com.dlaczny.runningrhythms.domain.InsightsState = com.dlaczny.runningrhythms.domain.InsightsState(), onAcceptPace: (com.dlaczny.runningrhythms.domain.PaceOffer) -> Unit = {}, onDeclinePace: (com.dlaczny.runningrhythms.domain.PaceOffer, String) -> Unit = { _, _ -> }) {
    val today = Dates.today()
    Screen(header = { H1(stringResource(R.string.tab_progress), 26.sp) }) {
        if (plan != null) {
            val check = remember(plan, activities) { com.dlaczny.runningrhythms.domain.PlanChecks.check(plan, activities, today, com.dlaczny.runningrhythms.currentLang()) }
            RrCard {
                val label = when (check.status) {
                    "behind" -> R.string.pc_behind; "ahead" -> R.string.pc_ahead; "on_track" -> R.string.pc_on_track; else -> R.string.pc_wait
                }
                Label(stringResource(R.string.pc_title), C.Text)
                Text(stringResource(label), fontSize = 15.sp, color = if (check.status == "on_track") C.Lime else C.Text)
                Muted(check.text)
                check.suggestedWeeklyKm?.takeIf { check.suggestReplan }?.let { km ->
                    androidx.compose.material3.TextButton(onClick = { onReplanFromActual(km) }) {
                        Text(stringResource(R.string.pc_replan, fmtNum(km)), color = C.Lime)
                    }
                }
            }
            raceOffer()
            PaceInsightsCard(plan, activities, athlete, insights, today, onAcceptPace, onDeclinePace)
            RrCard(onClick = onWeekly) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) { Label(stringResource(R.string.ws_title), C.Text); Muted(stringResource(R.string.ws_subtitle)) }
                    Chevron(color = C.Muted, size = 14.dp)
                }
            }
            val thisMonday = Dates.mondayOf(today)
            val weeks = plan.weeks.filter { it.start <= thisMonday }.takeLast(8)
            if (weeks.isNotEmpty()) {
                val done = weeks.map { w -> activities.filter { Dates.mondayOf(it.date) == w.start }.sumOf { it.distanceM } / 1000 }
                val top = (weeks.map { it.targetKm } + done).max().coerceAtLeast(1.0)
                RrCard {
                    Row { Label(stringResource(R.string.prog_mileage), C.Text); Box(Modifier.weight(1f)); Text(stringResource(R.string.prog_weeks_short, weeks.size), fontSize = 13.sp, color = C.Muted) }
                    Row(Modifier.fillMaxWidth().height(110.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.Bottom) {
                        repeat(8 - weeks.size) { Box(Modifier.weight(1f)) }
                        weeks.forEachIndexed { i, w ->
                            Row(Modifier.weight(1f).fillMaxHeight(), horizontalArrangement = Arrangement.spacedBy(2.dp), verticalAlignment = Alignment.Bottom) {
                                Box(Modifier.weight(1f).fillMaxHeight((done[i] / top).toFloat().coerceIn(0.02f, 1f)).clip(RoundedCornerShape(topStart = 3.dp, topEnd = 3.dp)).background(C.Lime))
                                Box(Modifier.weight(1f).fillMaxHeight((w.targetKm / top).toFloat().coerceIn(0.02f, 1f)).clip(RoundedCornerShape(topStart = 3.dp, topEnd = 3.dp)).background(C.Line))
                            }
                        }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        repeat(8 - weeks.size) { Box(Modifier.weight(1f)) }
                        weeks.forEach { Text("${it.index + 1}", fontSize = 11.sp, color = C.Muted, textAlign = TextAlign.Center, modifier = Modifier.weight(1f)) }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) { Dot(C.Lime, 8.dp); Text(stringResource(R.string.prog_done_legend), fontSize = 12.sp, color = C.Muted) }
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) { Dot(C.Line, 8.dp); Text(stringResource(R.string.prog_plan_legend), fontSize = 12.sp, color = C.Muted) }
                    }
                }
            }
            val past = plan.workouts.filter { it.date < today || it.completedActivityId != null }
            val monthKm = activities.filter { it.date.take(7) == today.take(7) }.sumOf { it.distanceM } / 1000
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                StatTile(stringResource(R.string.prog_workouts_done), "${past.count { it.completedActivityId != null }} / ${past.size}", Modifier.weight(1f))
                StatTile(stringResource(R.string.prog_this_month), "${Math.round(monthKm)} km", Modifier.weight(1f))
            }
        }

        val est = androidx.compose.runtime.remember(plan) { plan?.let { p -> Estimates.forPlan(p).let { e -> e.lastOrNull { p.weeks[it.weekIndex].start <= today } ?: e.firstOrNull() } } }
        val best = remember(activities) { Fitness.estimate(activities, today).efforts }
        val dists = listOf(RaceDistance.FIVE_K, RaceDistance.TEN_K, RaceDistance.HALF, RaceDistance.MARATHON)
        Label(stringResource(R.string.prog_forecasts))
        Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(C.Card)) {
            Row(Modifier.padding(horizontal = 16.dp, vertical = 10.dp)) {
                listOf(stringResource(R.string.common_distance), stringResource(R.string.prog_forecast), stringResource(R.string.prog_6mo), stringResource(R.string.prog_record)).forEachIndexed { i, t -> Text(t, fontSize = 12.sp, color = C.Muted, modifier = Modifier.weight(1f), textAlign = if (i == 0) TextAlign.Start else TextAlign.End) }
            }
            dists.forEach { d ->
                Divider()
                val rec = best.filter { Math.abs(it.distanceM - d.metres) < d.metres * 0.02 }.minByOrNull { it.timeSec }
                Row(Modifier.padding(horizontal = 16.dp, vertical = 12.dp)) {
                    Text(raceLabel(d), fontSize = 15.sp, color = C.Text, modifier = Modifier.weight(1f))
                    Text(est?.times?.get(d)?.let { Durations.formatDuration(it) } ?: "–", fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = C.Text, modifier = Modifier.weight(1f), textAlign = TextAlign.End)
                    Text(rec?.let { Durations.formatDuration(it.timeSec) } ?: "–", fontSize = 15.sp, color = C.Muted, modifier = Modifier.weight(1f), textAlign = TextAlign.End)
                    val pr = athlete?.records?.filter { it.distance == d }?.minByOrNull { it.timeSec }
                    Column(Modifier.weight(1f), horizontalAlignment = Alignment.End) {
                        Text(pr?.let { Durations.formatDuration(it.timeSec) } ?: "–", fontSize = 15.sp, color = C.Muted, textAlign = TextAlign.End)
                        pr?.date?.let { Text(it.take(4), fontSize = 11.sp, color = C.Muted) }
                    }
                }
            }
        }

        Muted(stringResource(R.string.prog_note))

        Label(stringResource(R.string.common_recent_runs))
        if (activities.isEmpty()) Muted(stringResource(R.string.prog_no_runs))
        else ListCard(activities.take(8).map { a ->
            {
                val w = plan?.workouts?.firstOrNull { a.id in it.activityIds }
                ListRow(
                    w?.title ?: a.name,
                    "${fmtDate(a.date)} · ${fmtKm(Math.round(a.distanceM / 100) / 10.0)} · ${Durations.formatDuration(a.durationSec)}" +
                        (if (a.distanceM > 0) " · ${fmtPaceSec(a.durationSec / (a.distanceM / 1000))}" else ""),
                    onClick = w?.let { { onOpen(it) } },
                )
            }
        })
    }
}
