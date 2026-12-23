package com.dlaczny.runningrhythms.ui

import com.dlaczny.runningrhythms.currentLang

import androidx.compose.ui.res.stringResource
import androidx.compose.ui.res.pluralStringResource
import com.dlaczny.runningrhythms.R
import com.dlaczny.runningrhythms.Txt

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.dlaczny.runningrhythms.domain.Activity
import com.dlaczny.runningrhythms.domain.Athlete
import com.dlaczny.runningrhythms.domain.Dates
import com.dlaczny.runningrhythms.domain.Durations
import com.dlaczny.runningrhythms.domain.Generator
import com.dlaczny.runningrhythms.domain.PaceMath
import com.dlaczny.runningrhythms.domain.Plan
import com.dlaczny.runningrhythms.domain.Race
import com.dlaczny.runningrhythms.domain.RaceDistance
import com.dlaczny.runningrhythms.domain.RaceForecast
import com.dlaczny.runningrhythms.domain.RaceForecasts
import com.dlaczny.runningrhythms.domain.RacePriority
import com.dlaczny.runningrhythms.domain.Replan
import java.util.UUID

private val DISTANCES = listOf(RaceDistance.FIVE_K, RaceDistance.TEN_K, RaceDistance.HALF, RaceDistance.MARATHON)

/** A finished run on the race's day close to its distance: the race result. */
private fun resultOf(r: Race, activities: List<Activity>): Activity? =
    activities.filter { it.date == r.date && Math.abs(it.distanceM - r.distance.metres) < r.distance.metres * 0.05 }.maxByOrNull { it.distanceM }

/**
 * The race list: every start, marked as one to race ("A race") or a training race. The plan is
 * built from it; after any change the plan must be regenerated.
 */
@Composable
fun RacesScreen(plan: Plan?, races: List<Race>, activities: List<Activity>, athlete: Athlete?, model: AppModel, busy: String?) {
    var editing by remember { mutableStateOf<Race?>(null) }
    editing?.let { r ->
        RaceEditor(r, isNew = races.none { it.id == r.id }, busy, onSave = { model.saveRace(it) }, onDelete = { model.deleteRace(it) }, onClose = { editing = null })
        return
    }
    val today = Dates.today()
    val upcoming = races.filter { it.date >= today }
    val past = races.filter { it.date < today }.reversed()
    val outside = Replan.races(plan, races, today).second.map { it.id }.toSet()

    Screen(actions = {
        SecondaryButton(stringResource(R.string.common_add), { editing = newRace(today) }, Modifier.width(110.dp), height = 44.dp)
    }) {
        Overline(stringResource(R.string.races_yours), C.Lime)
        H1(stringResource(R.string.tab_races))
        Muted(stringResource(R.string.races_intro))
        if (upcoming.isEmpty()) {
            NextGoal(races, activities, athlete, plan) { model.saveRace(it) }
        } else {
            Label(stringResource(R.string.races_upcoming))
            ListCard(upcoming.map { r -> { RaceRow(r, outside = r.id in outside, result = null) { editing = r } } })
            val forecasts = remember(plan, races) { if (plan == null) emptyList() else RaceForecasts.forPlan(plan, races, today, currentLang()) }
            forecasts.filter { it.raceDaySec != null && it.raceId !in outside }.forEach { ForecastCard(it) }
        }
        if (past.isNotEmpty()) {
            Label(stringResource(R.string.races_past))
            ListCard(past.map { r -> { RaceRow(r, outside = false, result = resultOf(r, activities)) { editing = r } } })
        }
    }
}

/** Time today and expected on race day, against the goal, with a plain verdict on whether the goal is realistic. */
@Composable
private fun ForecastCard(f: RaceForecast) {
    val (label, color) = when (f.verdict) {
        "comfortable", "on_target" -> stringResource(R.string.forecast_realistic) to C.GreenText
        "within_reach" -> stringResource(R.string.forecast_tight) to C.Lime
        "stretch" -> stringResource(R.string.forecast_stretch) to C.Orange
        "unrealistic" -> stringResource(R.string.forecast_unlikely) to C.Orange
        else -> null to C.Muted
    }
    RrCard {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                (f.name?.takeIf { it.isNotBlank() } ?: raceLabel(f.distance)) + " · " + fmtDotYear(f.date),
                fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = C.Text, modifier = Modifier.weight(1f),
            )
            label?.let { Badge(it, color, C.Card2) }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            f.nowSec?.let { StatTile(stringResource(R.string.forecast_today), Durations.formatDuration(it), Modifier.weight(1f), C.Card2) }
            f.raceDaySec?.let { StatTile(stringResource(R.string.forecast_race_day), Durations.formatDuration(it), Modifier.weight(1f), C.Card2) }
            f.goalTimeSec?.let { StatTile(stringResource(R.string.races_goal), Durations.formatDuration(it), Modifier.weight(1f), C.Card2) }
        }
        Muted(f.text)
    }
}

internal fun newRace(today: String) = Race(
    id = UUID.randomUUID().toString(), name = null, date = Dates.addDays(today, 7 * 12),
    distance = RaceDistance.HALF, goalTimeSec = null, priority = RacePriority.A,
)

@Composable
internal fun RaceRow(r: Race, outside: Boolean, result: Activity?, onClick: () -> Unit) {
    val color = if (r.priority == RacePriority.A) C.Lime else C.Orange
    Row(
        Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 16.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Box(Modifier.width(4.dp).height(48.dp).clip(RoundedCornerShape(2.dp)).background(color))
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text(Generator.raceTitle(r, currentLang()).let { if (r.name.isNullOrBlank()) raceLabel(r.distance) else it }, fontSize = 16.sp, fontWeight = FontWeight.SemiBold, color = C.Text)
            val weeks = Dates.daysBetween(Dates.today(), r.date) / 7
            Text(
                listOfNotNull(
                    fmtDotYear(r.date),
                    if (!r.name.isNullOrBlank()) raceLabel(r.distance) else null,
                    if (r.date >= Dates.today()) pluralStringResource(R.plurals.races_in_weeks, weeks, weeks) else null,
                ).joinToString(" · "),
                fontSize = 13.sp, color = C.Muted,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                if (r.priority == RacePriority.A) Badge(stringResource(R.string.race_a_badge), C.Lime, C.Card2) else Badge(stringResource(R.string.race_b_badge), C.Orange, C.Card2)
                if (outside) Badge(stringResource(R.string.race_outside), C.Muted, C.Card2)
            }
        }
        val right = result?.let { Durations.formatDuration(it.durationSec) } ?: r.goalTimeSec?.let { stringResource(R.string.common_goal_lc, Durations.formatDuration(it)) }
        right?.let { Text(it, style = Display, fontSize = 16.sp, color = if (result != null) C.GreenText else C.Text) }
    }
}

@Composable
internal fun RaceEditor(initial: Race, isNew: Boolean, busy: String?, onSave: (Race) -> Unit, onDelete: (String) -> Unit, onClose: () -> Unit, minDate: String = "2000-01-01") {
    BackHandler(onBack = onClose)
    var r by remember { mutableStateOf(initial) }
    var name by remember { mutableStateOf(initial.name.orEmpty()) }
    var confirmDelete by remember { mutableStateOf(false) }
    Screen(title = if (isNew) stringResource(R.string.race_new) else stringResource(R.string.race_start), onBack = onClose, bottom = {
        PrimaryButton(busy ?: stringResource(R.string.common_save), {
            onSave(r.copy(name = name.trim().ifEmpty { null }, goalTimeSec = if (r.priority == RacePriority.A) r.goalTimeSec else null))
            onClose()
        }, enabled = busy == null)
        if (!isNew) {
            if (confirmDelete) PrimaryButton(stringResource(R.string.race_confirm_delete), { onDelete(r.id); onClose() }, enabled = busy == null)
            else SecondaryButton(stringResource(R.string.race_delete), { confirmDelete = true }, enabled = busy == null)
        }
    }) {
        Label(stringResource(R.string.common_distance))
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            DISTANCES.forEach { d -> Choice(raceShort(d), r.distance == d, { r = r.copy(distance = d, goalTimeSec = null) }, Modifier.weight(1f)) }
        }
        TextInput(stringResource(R.string.race_name_optional), name) { name = it }
        DateField(stringResource(R.string.race_date), r.date, minDate = minDate) { it?.let { d -> r = r.copy(date = d) } }
        Label(stringResource(R.string.race_kind))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Choice(stringResource(R.string.race_kind_a), r.priority == RacePriority.A, { r = r.copy(priority = RacePriority.A) }, Modifier.weight(1f))
            Choice(stringResource(R.string.race_kind_b), r.priority == RacePriority.B, { r = r.copy(priority = RacePriority.B) }, Modifier.weight(1f))
        }
        Muted(
            if (r.priority == RacePriority.A) {
                stringResource(R.string.race_note_a)
            } else {
                stringResource(R.string.race_note_b)
            },
        )
        if (r.priority == RacePriority.A) {
            Label(stringResource(R.string.race_goal_time))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Choice(stringResource(R.string.race_no_goal), r.goalTimeSec == null, { r = r.copy(goalTimeSec = null) }, Modifier.weight(1f))
                Choice(stringResource(R.string.race_have_goal), r.goalTimeSec != null, { r = r.copy(goalTimeSec = r.goalTimeSec ?: defaultGoalFor(r.distance)) }, Modifier.weight(1f))
            }
            r.goalTimeSec?.let { g ->
                RrCard {
                    TimeWheels(g, { r = r.copy(goalTimeSec = it.takeIf { s -> s > 0 } ?: 60.0) }, seconds = false, maxHours = if (r.distance == RaceDistance.MARATHON) 7 else 4)
                    Text("${Durations.formatDuration(g)} · ${Durations.formatPace(g / (r.distance.metres / 1000))}/km", fontSize = 14.sp, color = C.Muted, modifier = Modifier.align(Alignment.CenterHorizontally))
                }
            }
        }
    }
}

private fun defaultGoalFor(d: RaceDistance) = when (d) {
    RaceDistance.FIVE_K -> 25 * 60.0
    RaceDistance.TEN_K -> 52 * 60.0
    RaceDistance.HALF -> 115 * 60.0
    RaceDistance.MARATHON -> 240 * 60.0
}

/** Weeks of focused training a new goal gets, after a short break. */
private fun goalWeeks(d: RaceDistance) = when (d) {
    RaceDistance.FIVE_K -> 8
    RaceDistance.TEN_K -> 10
    RaceDistance.HALF -> 12
    RaceDistance.MARATHON -> 16
}

/**
 * With no race ahead, offers a new goal: the chosen distance a little faster than the best time
 * known now (a race result, the plan's fitness, or Garmin's prediction), 1–2 weeks of easy running
 * away plus a full block.
 */
@Composable
private fun NextGoal(races: List<Race>, activities: List<Activity>, athlete: Athlete?, plan: Plan?, onAdd: (Race) -> Unit) {
    val lastA = races.lastOrNull { it.priority == RacePriority.A }
    var dist by remember { mutableStateOf(lastA?.distance ?: RaceDistance.HALF) }
    fun current(d: RaceDistance): Double? {
        val raced = races.filter { it.distance == d }.mapNotNull { resultOf(it, activities)?.durationSec }.minOrNull()
        val fromPlan = plan?.profile?.paceState?.let { ps ->
            val vdot = plan.weeks.lastOrNull { it.start <= Dates.today() }?.enduranceVdot ?: ps.endurance.vdot
            PaceMath.predictRaceTime(vdot, d.metres)
        }
        return raced ?: fromPlan ?: athlete?.predictions?.get(d)
    }
    val now = current(dist)
    // About 2–3 %: three minutes on a 1:45 half, a minute on a 45 min 10K.
    val goal = now?.let { Math.round(it * 0.975 / 10) * 10.0 }
    val date = Dates.addDays(Dates.mondayOf(Dates.today()), 7 * (goalWeeks(dist) + 2) + 6)
    RrCard {
        Text(stringResource(R.string.races_whats_next), style = Display, fontSize = 20.sp, color = C.Text)
        Muted(stringResource(R.string.races_next_intro))
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            DISTANCES.forEach { d -> Choice(raceShort(d), dist == d, { dist = d }, Modifier.weight(1f)) }
        }
        if (now != null && goal != null) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                StatTile(stringResource(R.string.races_now), Durations.formatDuration(now), Modifier.weight(1f))
                StatTile(stringResource(R.string.races_goal), Durations.formatDuration(goal), Modifier.weight(1f), C.Card2)
                StatTile(stringResource(R.string.race_start), fmtDot(date), Modifier.weight(1f))
            }
            Muted(pluralStringResource(R.plurals.races_goal_plan, goalWeeks(dist), goalWeeks(dist)))
            PrimaryButton(stringResource(R.string.races_add_goal), {
                onAdd(Race(UUID.randomUUID().toString(), Txt.s(R.string.races_goal_name, raceLabel(dist), Durations.formatDuration(goal)), date, dist, goal, RacePriority.A))
            }, height = 48.dp)
        } else {
            Muted(stringResource(R.string.races_unknown_time))
        }
    }
}
