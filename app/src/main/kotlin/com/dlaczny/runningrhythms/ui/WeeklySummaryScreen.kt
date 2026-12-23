package com.dlaczny.runningrhythms.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.dlaczny.runningrhythms.R
import androidx.compose.ui.unit.sp
import com.dlaczny.runningrhythms.domain.Activity
import com.dlaczny.runningrhythms.domain.Dates
import com.dlaczny.runningrhythms.domain.Durations
import com.dlaczny.runningrhythms.domain.Plan
import com.dlaczny.runningrhythms.domain.WeekItem
import com.dlaczny.runningrhythms.domain.WeeklySummary
import com.dlaczny.runningrhythms.domain.Workout
import kotlin.math.roundToInt

/** One week at a glance: what was done and missed, kilometres against the plan, how the marathon estimate moved. The AI reads the same thing with get_weekly_summary. */
@Composable
fun WeeklySummaryScreen(plan: Plan?, activities: List<Activity>, onOpen: (Workout) -> Unit, onBack: () -> Unit) {
    val today = Dates.today()
    var monday by rememberSaveable { mutableStateOf(Dates.mondayOf(today)) }
    val first = plan?.weeks?.firstOrNull()?.start
    val s = remember(plan, activities, monday) { plan?.let { WeeklySummary.build(it, activities, today, monday, com.dlaczny.runningrhythms.currentLang()) } }
    Screen(onBack = onBack, header = { H1(stringResource(R.string.ws_title), 24.sp) }) {
        if (s == null || plan == null) { Muted(stringResource(R.string.ws_no_plan)); return@Screen }
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            IconButton(stringResource(R.string.ws_prev), { monday = Dates.addDays(monday, -7) }) { Chevron(left = true) }
            Box(Modifier.weight(1f), contentAlignment = Alignment.Center) {
                Text(fmtWeekRange(monday) + if (s.inProgress) stringResource(R.string.ws_in_progress) else "", fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = C.Text)
            }
            IconButton(stringResource(R.string.ws_next), { monday = Dates.addDays(monday, 7) }) { Chevron() }
        }
        if (first != null && monday < first) { Muted(stringResource(R.string.ws_plan_starts, fmtDate(first))); return@Screen }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            StatTile(stringResource(R.string.ws_done_km), fmtKm(s.actualKm), Modifier.weight(1f))
            StatTile(if (s.inProgress) stringResource(R.string.ws_plan_so_far) else stringResource(R.string.ws_plan), fmtKm(if (s.inProgress) s.plannedSoFarKm else s.plannedKm), Modifier.weight(1f))
            StatTile(stringResource(R.string.ws_match), s.volumePercent?.let { "$it%" } ?: "–", Modifier.weight(1f))
        }
        RrCard { Body(s.text, size = 14.sp) }

        s.marathon?.let { m ->
            RrCard {
                Label(stringResource(R.string.ws_marathon))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(Durations.formatDuration(m.thisWeekSec), fontSize = 26.sp, fontWeight = FontWeight.Bold, color = C.Text, modifier = Modifier.weight(1f))
                    m.changeSec?.let { d ->
                        val sec = d.roundToInt()
                        Badge(
                            when { sec < 0 -> stringResource(R.string.ws_faster, -sec); sec > 0 -> stringResource(R.string.ws_slower, sec); else -> stringResource(R.string.ws_unchanged) },
                            fg = if (sec <= 0) C.GreenText else C.Muted,
                        )
                    }
                }
                m.raceDaySec?.let { Muted(stringResource(R.string.ws_race_day, fmtDate(m.raceDate!!), Durations.formatDuration(it))) }
                Muted(stringResource(R.string.ws_forecast_note))
            }
        }

        group(stringResource(R.string.ws_g_done), s.done, onOpen, plan)
        group(stringResource(R.string.ws_g_missed), s.missed, onOpen, plan)
        group(stringResource(R.string.ws_g_skipped), s.skipped, onOpen, plan)
        group(stringResource(R.string.ws_g_upcoming), s.upcoming, onOpen, plan)
        if (s.extraRuns.isNotEmpty()) {
            Label(stringResource(R.string.ws_extra))
            ListCard(s.extraRuns.map { r -> { ListRow(r.name, "${fmtDate(r.date)} · ${fmtKm(r.km)}") } })
        }
    }
}

@Composable
private fun group(title: String, items: List<WeekItem>, onOpen: (Workout) -> Unit, plan: Plan) {
    if (items.isEmpty()) return
    Label("$title (${items.size})")
    ListCard(items.map { it ->
        {
            val w = plan.workouts.firstOrNull { x -> x.id == it.workoutId }
            val off = when {
                it.status != "done" -> null
                it.distance == "ok" && it.pace == "ok" && (it.stepsOff ?: 0) == 0 -> stringResource(R.string.ws_on_plan)
                else -> listOfNotNull(
                    when (it.distance) { "shorter" -> stringResource(R.string.ws_shorter); "longer" -> stringResource(R.string.ws_longer); else -> null },
                    when (it.pace) { "fast" -> stringResource(R.string.ws_faster_pace); "slow" -> stringResource(R.string.ws_slower_pace); else -> null },
                    it.stepsOff?.takeIf { n -> n > 0 }?.let { n -> stringResource(R.string.ws_steps_off, n, it.stepsJudged ?: 0) },
                ).joinToString(", ")
            }
            val ak = it.actualKm
            val km = if (ak != null) stringResource(R.string.ws_km_of, fmtKm(Math.round(ak * 10) / 10.0), fmtKm(it.plannedKm)) else fmtKm(it.plannedKm)
            ListRow(it.title, "${fmtDayDot(it.date)} · $km" + (off?.let { o -> " · $o" } ?: ""), onClick = w?.let { x -> { onOpen(x) } })
        }
    })
}
