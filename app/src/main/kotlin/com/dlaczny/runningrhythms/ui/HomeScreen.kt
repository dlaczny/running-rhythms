package com.dlaczny.runningrhythms.ui

import com.dlaczny.runningrhythms.currentLang

import androidx.compose.ui.res.stringResource
import androidx.compose.ui.res.pluralStringResource
import com.dlaczny.runningrhythms.R

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.remember
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.dlaczny.runningrhythms.domain.RaceDistance
import com.dlaczny.runningrhythms.domain.Activity
import com.dlaczny.runningrhythms.domain.Dates
import com.dlaczny.runningrhythms.domain.Durations
import com.dlaczny.runningrhythms.domain.Estimates
import com.dlaczny.runningrhythms.domain.Plan
import com.dlaczny.runningrhythms.domain.Workout

/** Start screen: today's workout, this week, the last run and the countdown to the race. */
@Composable
fun HomeScreen(
    plan: Plan?, activities: List<Activity>, garmin: GarminState, busy: String?, model: AppModel,
    onNewPlan: () -> Unit, onOpen: (Workout) -> Unit, onSettings: () -> Unit, onGarmin: () -> Unit, onRaces: () -> Unit = {}, onGuide: () -> Unit = {}, onCalendar: () -> Unit = {}, onSupport: (com.dlaczny.runningrhythms.domain.SupportSession) -> Unit = {},
) {
    if (plan == null) { Welcome(garmin, onNewPlan, onGuide, onSettings); return }
    val today = Dates.today()
    val monday = Dates.mondayOf(today)
    val week = plan.weeks.firstOrNull { it.start == monday }
    Screen(
        header = {
            Text(fmtLongDate(today) + (week?.let { " · " + stringResource(R.string.home_week_of, it.index + 1, plan.weeks.size) } ?: ""), fontSize = 13.sp, color = C.Muted)
            H1(stringResource(R.string.tab_today), 26.sp)
        },
        actions = { IconButton(stringResource(R.string.settings_title), onSettings) { GearIcon() } },
    ) {
        val races by model.races.collectAsState()
        val shoes by model.shoes.collectAsState()
        RaceOfferCard(model, busy)
        if (garmin.needsSignIn) RrCard(onClick = onGarmin) {
            Text(stringResource(R.string.home_garmin_relogin), fontSize = 16.sp, fontWeight = androidx.compose.ui.text.font.FontWeight.SemiBold, color = C.Orange)
            Muted(stringResource(R.string.gar_relogin_title))
        }
        val update by model.update.collectAsState()
        (update as? com.dlaczny.runningrhythms.domain.UpdateResult.Available)?.let { u ->
            RrCard(onClick = onSettings) {
                Text(stringResource(R.string.home_update_available, u.release.version), fontSize = 16.sp, fontWeight = androidx.compose.ui.text.font.FontWeight.SemiBold, color = C.Lime)
            }
        }
        if (races.none { it.date >= today }) RrCard(onClick = onRaces) {
            Text(stringResource(R.string.races_whats_next), fontSize = 16.sp, fontWeight = androidx.compose.ui.text.font.FontWeight.SemiBold, color = C.Lime)
            Muted(stringResource(R.string.home_no_races))
        }
        val missed = remember(plan, today) { com.dlaczny.runningrhythms.domain.Reschedule.suggestAll(plan, today, currentLang()) }
        missed.firstOrNull()?.let { s ->
            val w = plan.workouts.first { it.id == s.workoutId }
            RrCard {
                Text(stringResource(R.string.home_missed), fontSize = 16.sp, fontWeight = androidx.compose.ui.text.font.FontWeight.SemiBold, color = C.Orange)
                Body("${fmtDayDot(s.workoutDate)}: ${s.title}")
                Muted(s.reason)
                Spacer(Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    SecondaryButton(stringResource(R.string.common_skip), { model.setSkipped(w, true) }, Modifier.weight(1f), enabled = busy == null, height = 48.dp)
                    if (s.action == "move" && s.newDate != null) {
                        PrimaryButton(stringResource(R.string.home_move_to, fmtDayDot(s.newDate!!)), { model.moveWorkout(w, s.newDate!!) }, Modifier.weight(1.6f), enabled = busy == null, height = 48.dp)
                    }
                }
            }
        }
        val todays = plan.workouts.filter { it.date == today && it.skipped == null }
        val support = plan.supportSessions.orEmpty().filter { it.date == today }
        val next = plan.workouts.firstOrNull { it.date > today && it.skipped == null && it.completedActivityId == null }
        if (todays.isNotEmpty()) {
            todays.forEach { w -> HeroCard(w, activities, stringResource(R.string.home_today_lc), shoes, onOpen) }
            support.forEach { s -> SupportCard(s, plan) { onSupport(s) } }
        } else {
            if (plan.weeks.isNotEmpty() && plan.weeks.first().start > today) {
                RrCard { Body(stringResource(R.string.home_plan_starts, fmtDayDot(plan.workouts.first().date))) }
            } else if (support.isEmpty()) {
                RrCard { Body(stringResource(R.string.home_rest_day)); Muted(stringResource(R.string.home_rest_hint)) }
            }
            support.forEach { s -> SupportCard(s, plan) { onSupport(s) } }
            next?.let { HeroCard(it, activities, fmtDayDot(it.date), shoes, onOpen) }
        }

        // The next two workouts after the one on the big card, in a short list.
        val heroDate = if (todays.isNotEmpty()) today else next?.date
        val upcoming = plan.workouts.filter { heroDate != null && it.date > heroDate && it.skipped == null && it.completedActivityId == null }.take(2)
        if (upcoming.isNotEmpty() || week != null) UpNext(upcoming, week?.targetKm, monday, activities, onOpen, onCalendar)

        activities.firstOrNull()?.let { a ->
            val w = plan.workouts.firstOrNull { a.id in it.activityIds }
            RrCard(onClick = w?.let { { onOpen(it) } }) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                    Box(Modifier.size(40.dp).clip(RoundedCornerShape(12.dp)).background(if (w != null) androidx.compose.ui.graphics.Color(0xFF1E3A2B) else C.Card2), contentAlignment = Alignment.Center) {
                        Text(if (w != null) "✓" else "•", color = C.GreenText, fontSize = 18.sp)
                    }
                    Column(Modifier.weight(1f)) {
                        Text(stringResource(R.string.home_last_run) + (w?.let { ": ${typeLabel(it.type).lowercase()}" } ?: ""), fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = C.Text)
                        Text(
                            "${fmtDate(a.date)} · ${fmtKm(Math.round(a.distanceM / 100) / 10.0)}" +
                                (if (a.distanceM > 0) " · ${fmtPaceSec(a.durationSec / (a.distanceM / 1000))}" else ""),
                            fontSize = 13.sp, color = C.Muted,
                        )
                    }
                    if (w != null) Chevron(color = C.Muted, size = 14.dp)
                }
            }
        }

        val goal = plan.profile.races.maxByOrNull { it.date }
        val est = androidx.compose.runtime.remember(plan) { Estimates.forPlan(plan) }
        if (goal != null) {
            val days = Dates.daysBetween(today, goal.date)
            val now = est.lastOrNull { plan.weeks[it.weekIndex].start <= today } ?: est.firstOrNull()
            RrCard {
                Row {
                    Column(Modifier.weight(1f)) {
                        Text(stringResource(R.string.home_to_race), fontSize = 13.sp, color = C.Muted)
                        Text(if (days > 0) pluralStringResource(R.plurals.days_count, days, days) else if (days == 0) stringResource(R.string.home_race_today) else stringResource(R.string.home_after_race), style = Display, fontSize = 20.sp, color = C.Text)
                    }
                    now?.let {
                        Column(Modifier.weight(1f)) {
                            Text(stringResource(R.string.home_race_now, raceShort(goal.distance)), fontSize = 13.sp, color = C.Muted)
                            Text(Durations.formatDuration(it.times.getValue(goal.distance)), style = Display, fontSize = 20.sp, color = C.Text)
                        }
                    }
                }
                val atRace = Estimates.forRace(plan, goal, est)
                atRace?.let { Muted(stringResource(R.string.home_at_race, Durations.formatDuration(it.times.getValue(goal.distance))) + (goal.goalTimeSec?.let { g -> " · " + stringResource(R.string.common_goal_lc, Durations.formatDuration(g)) } ?: "")) }
                    ?: goal.goalTimeSec?.let { Muted(stringResource(R.string.home_goal_only, Durations.formatDuration(it))) }
                Muted(if (goal.distance == RaceDistance.MARATHON) stringResource(R.string.home_note_marathon) else stringResource(R.string.home_note))
            }
        }
        if (garmin.signedIn) SecondaryButton(busy ?: stringResource(R.string.common_push_7), { model.pushUpcoming(7) }, enabled = busy == null, height = 48.dp)
    }
}

/** The big card for one workout, tinted with its colour. */
@Composable
fun HeroCard(w: Workout, activities: List<Activity>, whenLabel: String, shoes: com.dlaczny.runningrhythms.domain.ShoeData, onOpen: (Workout) -> Unit) {
    val light = typeLight(w.type)
    RrCard(color = typeTint(w.type), onClick = { onOpen(w) }, padding = 20.dp) {
        Row {
            Overline("${typeLabel(w.type)} · $whenLabel", light)
            Box(Modifier.weight(1f))
            Text(stringResource(R.string.common_approx, Durations.formatDuration(w.estDurationSec)), fontSize = 13.sp, color = light)
        }
        Text(w.title, style = Display, fontSize = 28.sp, lineHeight = 30.sp, color = C.Text)
        Text(stepSummary(w), fontSize = 15.sp, lineHeight = 21.sp, color = C.Text.copy(alpha = 0.85f))
        StepBars(w)
        val advised = if (w.completedActivityId == null) shoes.recommendedFor(w.type) else emptyList()
        if (advised.isNotEmpty()) Text(stringResource(R.string.wk_shoes) + ": " + advised.joinToString(", ") { it.first.name }, fontSize = 14.sp, color = C.Text.copy(alpha = 0.85f))
        val done = androidx.compose.runtime.remember(w, activities) { w.run(activities.associateBy { it.id }) }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.padding(top = 4.dp)) {
            when {
                done != null -> { Dot(C.Green, 8.dp); Text(stringResource(R.string.home_done_detail, fmtKm(Math.round(done.distanceM / 100) / 10.0), Durations.formatDuration(done.durationSec)), fontSize = 14.sp, color = C.GreenText) }
                com.dlaczny.runningrhythms.domain.Watch.state(w) == com.dlaczny.runningrhythms.domain.WatchState.OUTDATED -> { Dot(C.Orange, 8.dp); Text(stringResource(R.string.home_watch_outdated), fontSize = 14.sp, color = C.Orange) }
                w.garmin != null -> { Dot(C.Green, 8.dp); Text(stringResource(R.string.home_on_watch_gc), fontSize = 14.sp, color = C.GreenText) }
                else -> { Dot(C.Dim, 8.dp); Text(stringResource(R.string.home_not_on_watch, fmtKm(w.plannedKm)), fontSize = 14.sp, color = C.Muted) }
            }
        }
    }
}

@Composable
private fun UpNext(upcoming: List<Workout>, targetKm: Double?, monday: String, activities: List<Activity>, onOpen: (Workout) -> Unit, onCalendar: () -> Unit) {
    val doneKm = activities.filter { Dates.mondayOf(it.date) == monday }.sumOf { it.distanceM } / 1000
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(stringResource(R.string.home_next), fontSize = 20.sp, fontWeight = FontWeight.SemiBold, color = C.Text, modifier = Modifier.weight(1f))
            Row(Modifier.clip(RoundedCornerShape(10.dp)).clickable(onClick = onCalendar).padding(horizontal = 6.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(stringResource(R.string.home_whole_week), fontSize = 15.sp, color = C.Text)
                Chevron(color = C.Text, size = 14.dp)
            }
        }
        if (upcoming.isNotEmpty()) ListCard(upcoming.map { w ->
            {
                Row(Modifier.fillMaxWidth().clickable { onOpen(w) }.padding(horizontal = 18.dp, vertical = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text("${DAY_TAG[Dates.weekday(w.date)]} ${w.date.takeLast(2).trimStart('0')}", fontSize = 16.sp, color = C.Muted, modifier = Modifier.width(64.dp))
                    Dot(typeColor(w.type), 18.dp)
                    Text(typeLabel(w.type), fontSize = 16.sp, fontWeight = FontWeight.SemiBold, color = C.Text, modifier = Modifier.weight(1f).padding(start = 14.dp))
                    Text(fmtKm(w.plannedKm), fontSize = 16.sp, color = C.Text)
                }
            }
        })
        if (targetKm != null) {
            Text(stringResource(R.string.home_this_week, fmtNum(Math.round(doneKm).toDouble()), fmtNum(targetKm)), fontSize = 13.sp, color = C.Muted)
            ProgressBar(if (targetKm > 0) (doneKm / targetKm).toFloat() else 0f)
        }
    }
}

/** First screen without a plan: what the app does, and the way in. */
@Composable
private fun Welcome(garmin: GarminState, onNewPlan: () -> Unit, onGuide: () -> Unit, onSettings: () -> Unit) {
    Screen(actions = { IconButton(stringResource(R.string.settings_title), onSettings) { GearIcon() } }, bottom = {
        PrimaryButton(stringResource(R.string.home_lets_go), onNewPlan)
        SecondaryButton(stringResource(R.string.guide_title), onGuide)
        Muted(if (garmin.signedIn) stringResource(R.string.home_garmin_connected) else stringResource(R.string.home_connect_first))
    }) {
        Box(Modifier.padding(top = 40.dp).size(72.dp).clip(RoundedCornerShape(18.dp)).background(C.Card), contentAlignment = Alignment.Center) {
            Text("RR", style = Display, fontSize = 30.sp, color = C.Lime, fontStyle = androidx.compose.ui.text.font.FontStyle.Italic)
        }
        Overline("Running Rhythms", C.Lime)
        H1(stringResource(R.string.home_tagline), 40.sp)
        Body(stringResource(R.string.home_pitch), C.Muted, 16.sp)
        listOf(stringResource(R.string.home_feat1), stringResource(R.string.home_feat2), stringResource(R.string.home_feat3)).forEach {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) { Dot(C.Lime, 8.dp); Body(it) }
        }
    }
}
