package com.dlaczny.runningrhythms.ui

import com.dlaczny.runningrhythms.currentLang

import androidx.compose.ui.res.stringResource
import androidx.compose.ui.res.pluralStringResource
import com.dlaczny.runningrhythms.R

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.SelectableDates
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.dlaczny.runningrhythms.domain.Dates
import com.dlaczny.runningrhythms.domain.Durations
import com.dlaczny.runningrhythms.domain.FitnessEstimate
import com.dlaczny.runningrhythms.domain.Athlete
import androidx.compose.runtime.collectAsState
import com.dlaczny.runningrhythms.domain.GenerateOptions
import com.dlaczny.runningrhythms.domain.Generator
import com.dlaczny.runningrhythms.domain.IsoDate
import com.dlaczny.runningrhythms.domain.Level
import com.dlaczny.runningrhythms.domain.Onboarding
import com.dlaczny.runningrhythms.Txt
import com.dlaczny.runningrhythms.domain.PaceMath
import com.dlaczny.runningrhythms.domain.PaceStates
import com.dlaczny.runningrhythms.domain.PaceZone
import com.dlaczny.runningrhythms.domain.Phase
import com.dlaczny.runningrhythms.domain.Plan
import com.dlaczny.runningrhythms.domain.Profile
import com.dlaczny.runningrhythms.domain.Race
import com.dlaczny.runningrhythms.domain.RaceDistance
import com.dlaczny.runningrhythms.domain.RacePriority
import com.dlaczny.runningrhythms.domain.RecentRace
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset

/** Distances the wizard asks current times for. */
private val TIME_DISTANCES = listOf(RaceDistance.FIVE_K, RaceDistance.TEN_K, RaceDistance.HALF, RaceDistance.MARATHON)
private fun RaceDistance.km() = metres / 1000.0

private fun defaultGoal(d: RaceDistance) = when (d) {
    RaceDistance.FIVE_K -> 25 * 60.0
    RaceDistance.TEN_K -> 52 * 60.0
    RaceDistance.HALF -> 1 * 3600 + 55 * 60.0
    RaceDistance.MARATHON -> 4 * 3600.0
}

private fun defaultProfile() = Profile(
    name = "",
    races = emptyList(),
    recentRace = RecentRace(10.0, 0.0),
    currentWeeklyKm = 25.0,
    longestRecentRunKm = 12.0,
    runDays = listOf(1, 3, 6),
    longRunDay = 6,
    level = Level.INTERMEDIATE,
    startDate = Dates.today(),
)

/** What the wizard collects before it becomes a [Profile]. */
private data class Draft(
    /** Every upcoming race, as in the Races tab. Races too far away stay in the list but not in the plan. */
    val races: List<Race> = emptyList(),
    /** Current times by distance, in seconds. */
    val times: Map<RaceDistance, Double> = emptyMap(),
    /** Where each time came from: [SOURCE_RUN] or [SOURCE_PREDICTION]; absent when typed in. */
    val sources: Map<RaceDistance, String> = emptyMap(),
)

private fun draftOf(p: Profile, races: List<Race>): Draft {
    val recent = TIME_DISTANCES.firstOrNull { Math.abs(it.km() - p.recentRace.distanceKm) < 0.05 }
    return Draft(
        races = races.sortedBy { it.date },
        times = if (recent != null && p.recentRace.timeSec > 0) mapOf(recent to p.recentRace.timeSec) else emptyMap(),
    )
}

/** The races that fit in a plan starting on [start]: upcoming and within its longest length. */
private fun Draft.planRaces(start: IsoDate): List<Race> {
    val last = Dates.addDays(Dates.mondayOf(start), 7 * Generator.MAX_WEEKS - 1)
    return races.filter { it.date >= start && it.date <= last }.sortedBy { it.date }
}

/** The current time that says most about fitness: the one with the highest VDOT. */
private fun Draft.bestTime(): RecentRace? = times.entries
    .maxByOrNull { PaceMath.vdotFromRace(it.key.metres, it.value) }
    ?.let { RecentRace(it.key.km(), it.value) }

/**
 * Builds a new plan in four steps: the training week, the races (the same list as the Races tab),
 * current fitness (from Garmin when signed in), and a preview of the plan.
 */
@Composable
fun WizardScreen(model: AppModel, initial: Profile?, races: List<Race>, garmin: GarminState, busy: String?, onDone: () -> Unit, onCancel: () -> Unit, skipConnect: Boolean = false) {
    var p by remember {
        mutableStateOf(initial?.let { it.copy(startDate = maxOf(it.startDate, Dates.today()), paceState = null) } ?: defaultProfile())
    }
    // Upcoming races come from the race list; without one, from the plan being edited.
    var d by remember {
        val upcoming = races.filter { it.date >= Dates.today() }
        val base = initial ?: defaultProfile()
        mutableStateOf(draftOf(base, upcoming.ifEmpty { base.races.filter { it.date >= Dates.today() } }))
    }
    // A new plan starts by connecting Garmin when it isn't yet: everything after that fills itself in.
    val withConnect = remember { initial == null && !garmin.signedIn && !skipConnect }
    var connecting by remember { mutableStateOf(withConnect) }
    LaunchedEffect(garmin.signedIn) { if (garmin.signedIn) connecting = false }
    if (connecting) {
        ConnectStep(garmin, model, busy, onSkip = { connecting = false }, onCancel = onCancel)
        return
    }
    var step by remember { mutableIntStateOf(0) }
    var editing by remember { mutableStateOf<Race?>(null) }
    editing?.let { r ->
        RaceEditor(
            r, isNew = d.races.none { it.id == r.id }, busy = null,
            onSave = { saved -> d = d.copy(races = (d.races.filter { it.id != saved.id } + saved).sortedBy { it.date }) },
            onDelete = { id -> d = d.copy(races = d.races.filter { it.id != id }) },
            onClose = { editing = null },
            minDate = p.startDate,
        )
        return
    }
    val planRaces = d.planRaces(p.startDate)
    val profile = d.bestTime()?.let { p.copy(races = planRaces, recentRace = it) } ?: p.copy(races = planRaces)
    val weeks = planRaces.lastOrNull()?.let { Dates.daysBetween(Dates.mondayOf(p.startDate), Dates.mondayOf(it.date)) / 7 + 1 } ?: 0

    val problem: String? = when (step) {
        0 -> when {
            p.runDays.size < 3 -> stringResource(R.string.wiz_min_days)
            p.longRunDay !in p.runDays -> stringResource(R.string.wiz_long_day)
            (p.altRunDays?.size ?: 3) < 3 -> stringResource(R.string.wiz_alt_days)
            else -> null
        }
        1 -> when {
            d.races.none { it.date >= p.startDate } -> stringResource(R.string.wiz_add_race)
            planRaces.isEmpty() -> stringResource(R.string.wiz_races_far, Generator.MAX_WEEKS)
            planRaces.groupBy { Dates.mondayOf(it.date) }.any { it.value.size > 1 } -> stringResource(R.string.wiz_one_per_week)
            else -> null
        }
        2 -> if (d.times.isEmpty()) stringResource(R.string.wiz_need_time) else null
        else -> null
    }

    Screen(
        onBack = { if (step == 0) onCancel() else step-- },
        header = {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                repeat(4) { i -> Box(Modifier.weight(1f).height(4.dp).clip(RoundedCornerShape(2.dp)).background(if (i <= step) C.Lime else C.Line)) }
            }
        },
        actions = {
            if (step == 1) SecondaryButton(stringResource(R.string.common_add), { editing = newRace(Dates.today()) }, Modifier.width(110.dp), height = 44.dp)
        },
        bottom = {
            if (step < 3) {
                problem?.let { Text(it, color = C.Red, fontSize = 14.sp) }
                if (step == 1 && problem == null) Muted(pluralStringResource(R.plurals.wiz_plan_length, weeks, weeks, fmtDotYear(planRaces.last().date)))
                PrimaryButton(stringResource(R.string.wiz_next), { step++ }, enabled = problem == null)
            } else {
                PrimaryButton(busy ?: stringResource(R.string.wiz_save_go), { model.createPlan(profile, d.races.filter { it.date >= p.startDate }, onDone) }, enabled = busy == null)
                SecondaryButton(stringResource(R.string.wiz_change), { step = 0 })
            }
        },
    ) {
        if (step < 3) Overline(stringResource(R.string.wiz_step, step + 1))
        when (step) {
            0 -> ScheduleStep(p) { p = it }
            1 -> RacesStep(d, planRaces, onEdit = { editing = it }, onGoal = { g -> d = d.copy(races = (d.races + g).sortedBy { it.date }) })
            2 -> FitnessStep(d, p, model, garmin, busy, { d = it }, { p = it })
            else -> PreviewStep(profile, planRaces)
        }
    }
}

// ---------- step 2: the races ----------

@Composable
private fun RacesStep(d: Draft, planRaces: List<Race>, onEdit: (Race) -> Unit, onGoal: (Race) -> Unit) {
    H1(stringResource(R.string.races_yours_h))
    Muted(stringResource(R.string.wiz_races_intro))
    val upcoming = d.races.filter { it.date >= Dates.today() }
    if (upcoming.isEmpty()) {
        RrCard { Muted(stringResource(R.string.wiz_no_races)) }
        // No race booked: a goal distance some weeks ahead stands in for one.
        RrCard {
            Text(stringResource(R.string.onb_goal_title), fontSize = 16.sp, fontWeight = FontWeight.SemiBold, color = C.Text)
            Muted(stringResource(R.string.onb_goal_body))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TIME_DISTANCES.forEach { dist ->
                    Choice(raceShort(dist), false, {
                        val weeks = Onboarding.suggestedWeeks(dist)
                        onGoal(Onboarding.goalRace(dist, weeks, Dates.today(), java.util.UUID.randomUUID().toString(), Txt.s(R.string.onb_goal_name, raceLabel(dist))))
                    }, Modifier.weight(1f))
                }
            }
        }
        return
    }
    val inPlan = planRaces.map { it.id }.toSet()
    ListCard(upcoming.map { r -> { RaceRow(r, outside = r.id !in inPlan, result = null) { onEdit(r) } } })
}

// ---------- before step 1: Garmin ----------

@Composable
private fun ConnectStep(garmin: GarminState, model: AppModel, busy: String?, onSkip: () -> Unit, onCancel: () -> Unit) {
    Screen(onBack = onCancel, bottom = {
        SecondaryButton(stringResource(R.string.wiz_skip_connect), onSkip, enabled = busy == null)
    }) {
        Overline(stringResource(R.string.wiz_to_start))
        H1(stringResource(R.string.wiz_connect_title))
        Body(stringResource(R.string.wiz_will_fetch), C.Muted, 16.sp)
        listOf(
            stringResource(R.string.wiz_fetch1),
            stringResource(R.string.wiz_fetch2),
            stringResource(R.string.wiz_fetch3),
            stringResource(R.string.wiz_fetch4),
        ).forEach {
            Row(verticalAlignment = Alignment.Top, horizontalArrangement = Arrangement.spacedBy(12.dp)) { Box(Modifier.padding(top = 8.dp)) { Dot(C.Lime, 8.dp) }; Body(it) }
        }
        Muted(stringResource(R.string.wiz_login_once))
        RrCard { GarminSignIn(garmin, model, busy) }
    }
}

// ---------- step 2: current fitness ----------

@Composable
private fun FitnessStep(d: Draft, p: Profile, model: AppModel, garmin: GarminState, busy: String?, set: (Draft) -> Unit, setP: (Profile) -> Unit) {
    var est by remember { mutableStateOf<FitnessEstimate?>(null) }
    var asked by remember { mutableStateOf(false) }
    val athlete by model.athlete.collectAsState()
    // Latest values for the callback, which runs after the fetch.
    val dNow by androidx.compose.runtime.rememberUpdatedState(d)
    val pNow by androidx.compose.runtime.rememberUpdatedState(p)
    fun fetch() {
        asked = true
        model.estimateFitness { e, a ->
            est = e
            val fromRuns = TIME_DISTANCES.mapNotNull { dist ->
                e.efforts.filter { Math.abs(it.distanceM - dist.metres) < dist.metres * 0.02 }.minByOrNull { it.timeSec }?.let { dist to it.timeSec }
            }.toMap()
            // Garmin's predictions only stand in when the last six months have no race-length run.
            val predicted = if (fromRuns.isEmpty()) a.predictions.filterKeys { it in TIME_DISTANCES } else emptyMap()
            val cur = dNow
            set(cur.copy(
                times = cur.times + predicted + fromRuns,
                sources = cur.sources + predicted.mapValues { SOURCE_PREDICTION } + fromRuns.mapValues { SOURCE_RUN },
            ))
            setP(pNow.copy(currentWeeklyKm = e.currentWeeklyKm, longestRecentRunKm = e.longestRecentRunKm, level = e.suggestedLevel))
        }
    }
    LaunchedEffect(garmin.signedIn) { if (garmin.signedIn && !asked && busy == null) fetch() }

    H1(stringResource(R.string.wiz_how_now))
    when {
        !garmin.signedIn -> RrCard {
            Text(stringResource(R.string.wiz_connect_title), fontSize = 16.sp, fontWeight = FontWeight.SemiBold, color = C.Text)
            Muted(stringResource(R.string.wiz_connect_hint))
            GarminSignIn(garmin, model, busy)
        }
        est == null -> RrCard {
            Muted(busy ?: stringResource(R.string.wiz_not_fetched))
            if (busy == null) SecondaryButton(stringResource(R.string.wiz_fetch_fitness), { fetch() }, height = 48.dp)
        }
        else -> {
            val e = est!!
            Muted(pluralStringResource(R.plurals.wiz_from_garmin, e.runs, e.runs))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                StatTile(stringResource(R.string.wiz_avg_week), "${fmtNum(e.currentWeeklyKm)} km", Modifier.weight(1f))
                StatTile(stringResource(R.string.wiz_runs_week), fmtNum(e.runsPerWeek), Modifier.weight(1f))
                StatTile(stringResource(R.string.wiz_longest), "${fmtNum(e.longestRecentRunKm)} km", Modifier.weight(1f))
            }
        }
    }
    if (est != null) athlete?.let { GarminInsight(it, d, set) }

    Label(stringResource(R.string.wiz_current_times))
    if (d.times.isEmpty()) RrCard {
        Text(stringResource(R.string.onb_estimate_title), fontSize = 16.sp, fontWeight = FontWeight.SemiBold, color = C.Text)
        Muted(stringResource(R.string.onb_estimate_body))
        SecondaryButton(stringResource(R.string.onb_estimate_btn), {
            val e = Onboarding.estimatedResult(p.level)
            set(d.copy(times = d.times + (RaceDistance.FIVE_K to e.timeSec), sources = d.sources + (RaceDistance.FIVE_K to SOURCE_ESTIMATE)))
        }, height = 48.dp)
    }
    CurrentTimes(d, athlete, set)

    Label(stringResource(R.string.wiz_current_training))
    Stepper(stringResource(R.string.wiz_km_week), p.currentWeeklyKm, 1.0, "km", { setP(p.copy(currentWeeklyKm = it)) })
    // Say where the number comes from, but only while it is still the Garmin value (not after a manual change).
    est?.let { if (p.currentWeeklyKm == it.currentWeeklyKm) Muted(stringResource(R.string.wiz_km_week_source)) }
    Stepper(stringResource(R.string.wiz_longest_run), p.longestRecentRunKm, 1.0, "km", { setP(p.copy(longestRecentRunKm = it)) }, max = 60.0)
    Label(stringResource(R.string.wiz_experience))
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        listOf(Level.BEGINNER to stringResource(R.string.wiz_lvl_beginner), Level.INTERMEDIATE to stringResource(R.string.wiz_lvl_regular), Level.ADVANCED to stringResource(R.string.wiz_lvl_advanced)).forEach { (l, t) ->
            Choice(t, p.level == l, { setP(p.copy(level = l)) }, Modifier.weight(1f))
        }
    }

    d.bestTime()?.let { best ->
        val paces = runCatching { PaceStates.paces(PaceStates.fromRecentRace(best)) }.getOrNull() ?: return@let
        RrCard {
            Label(stringResource(R.string.wiz_paces))
            PaceLine(stringResource(R.string.wiz_pace_speed), fmtPace(paces.getValue(PaceZone.INTERVAL)), C.Orange)
            PaceLine(stringResource(R.string.zone4_name), fmtPace(paces.getValue(PaceZone.THRESHOLD)), C.Red)
            PaceLine(stringResource(R.string.wiz_pace_endurance), fmtPace(paces.getValue(PaceZone.MARATHON)), C.Purple)
            PaceLine(stringResource(R.string.wiz_pace_easy), fmtPace(paces.getValue(PaceZone.EASY)), C.Green)
        }
    }
}

private const val SOURCE_RUN = "run"
private const val SOURCE_PREDICTION = "prediction"
private const val SOURCE_ESTIMATE = "estimate"

/** What Garmin's own numbers say: VO2max, predicted times and all-time records. */
@Composable
private fun GarminInsight(a: Athlete, d: Draft, set: (Draft) -> Unit) {
    if (a.predictions.isEmpty() && a.vo2max == null && a.records.isEmpty()) return
    RrCard {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(stringResource(R.string.wiz_garmin_about), fontSize = 16.sp, fontWeight = FontWeight.SemiBold, color = C.Text, modifier = Modifier.weight(1f))
            a.vo2max?.let { Badge("VO2max ${fmtNum(Math.round(it * 10) / 10.0)}", C.Lime, C.Card2) }
        }
        if (a.predictions.isNotEmpty()) {
            Label(stringResource(R.string.wiz_watch_predictions))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TIME_DISTANCES.forEach { dist ->
                    StatTile(raceShort(dist), a.predictions[dist]?.let { Durations.formatDuration(it) } ?: "–", Modifier.weight(1f))
                }
            }
            val usable = a.predictions.filterKeys { it in TIME_DISTANCES }
            val alreadyUsed = usable.keys.all { d.sources[it] == SOURCE_PREDICTION && d.times[it] == usable[it] }
            if (!alreadyUsed) SecondaryButton(stringResource(R.string.wiz_use_predictions), {
                set(d.copy(times = d.times + usable, sources = d.sources + usable.mapValues { SOURCE_PREDICTION }))
            }, height = 44.dp)
            Muted(stringResource(R.string.wiz_predictions_note))
        }
        if (a.records.isNotEmpty()) {
            Label(stringResource(R.string.wiz_records))
            Muted(stringResource(R.string.wiz_records_note))
            a.records.forEach { r ->
                Row {
                    Text(raceLabel(r.distance), fontSize = 14.sp, color = C.Muted, modifier = Modifier.weight(1f))
                    Text(Durations.formatDuration(r.timeSec) + (r.date?.let { "  ·  ${fmtDotYear(it)}" } ?: ""), fontSize = 14.sp, color = C.Text)
                }
            }
        }
    }
}

@Composable
fun PaceLine(label: String, value: String, color: androidx.compose.ui.graphics.Color) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Dot(color, 8.dp)
        Text(label, fontSize = 14.sp, color = C.Text, modifier = Modifier.weight(1f))
        Text(value, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = C.Text)
    }
}

@Composable
private fun CurrentTimes(d: Draft, athlete: Athlete?, set: (Draft) -> Unit) {
    var open by remember { mutableStateOf<RaceDistance?>(null) }
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(C.Card)) {
        TIME_DISTANCES.forEachIndexed { i, dist ->
            if (i > 0) Divider()
            val t = d.times[dist]
            Row(
                Modifier.fillMaxWidth().clickable { open = if (open == dist) null else dist }.padding(horizontal = 16.dp, vertical = 14.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Text(raceLabel(dist), fontSize = 15.sp, color = C.Text, modifier = Modifier.weight(1f))
                if (t != null) {
                    when (d.sources[dist]) {
                        SOURCE_RUN -> Badge(stringResource(R.string.wiz_from_run))
                        SOURCE_PREDICTION -> Badge(stringResource(R.string.wiz_prediction), C.Orange, C.Card2)
                        SOURCE_ESTIMATE -> Badge(stringResource(R.string.onb_estimate_badge), C.Orange, C.Card2)
                    }
                    Text(Durations.formatDuration(t), style = Display, fontSize = 18.sp, color = C.Text)
                } else {
                    Text(stringResource(R.string.wiz_never), fontSize = 15.sp, color = C.Muted)
                }
            }
            if (open == dist) {
                Column(Modifier.padding(horizontal = 16.dp).padding(bottom = 14.dp), verticalArrangement = Gap) {
                    val seed = t ?: athlete?.predictions?.get(dist)
                        ?: d.bestTime()?.let { b -> PaceMath.predictRaceTime(PaceMath.vdotFromRace(b.distanceKm * 1000, b.timeSec), dist.metres) }
                        ?: defaultGoal(dist)
                    if (t == null) LaunchedEffect(dist) { set(d.copy(times = d.times + (dist to Math.round(seed).toDouble()), sources = d.sources - dist)) }
                    TimeWheels(t ?: seed, { set(d.copy(times = d.times + (dist to it), sources = d.sources - dist)) }, seconds = true, maxHours = if (dist == RaceDistance.MARATHON) 7 else 3)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        SecondaryButton(stringResource(R.string.wiz_never_btn), { set(d.copy(times = d.times - dist, sources = d.sources - dist)); open = null }, Modifier.weight(1f), height = 44.dp)
                        PrimaryButton(stringResource(R.string.common_done), { open = null }, Modifier.weight(1f), height = 44.dp)
                    }
                }
            }
        }
    }
}

// ---------- step 3: the training week ----------

@Composable
private fun ScheduleStep(p: Profile, set: (Profile) -> Unit) {
    H1(stringResource(R.string.wiz_when))
    Label(stringResource(R.string.wiz_run_days))
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        DAY_TAG.forEachIndexed { day, label ->
            DayToggle(label, day in p.runDays, {
                val days = if (day in p.runDays) p.runDays - day else (p.runDays + day).sorted()
                val long = if (p.longRunDay in days) p.longRunDay else days.lastOrNull() ?: p.longRunDay
                set(p.copy(runDays = days, longRunDay = long, altRunDays = p.altRunDays?.let { a -> (a + long).distinct().sorted() }))
            }, Modifier.weight(1f))
        }
    }
    val n = p.runDays.size
    Muted(pluralStringResource(R.plurals.wiz_runs_per_week, n, n))
    Label(stringResource(R.string.wiz_every_other))
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Choice(stringResource(R.string.wiz_same), p.altRunDays == null, { set(p.copy(altRunDays = null)) }, Modifier.weight(1f))
        Choice(stringResource(R.string.wiz_other_days), p.altRunDays != null, { set(p.copy(altRunDays = p.altRunDays ?: p.runDays)) }, Modifier.weight(1f))
    }
    p.altRunDays?.let { alt ->
        Muted(stringResource(R.string.wiz_alt_note))
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            DAY_TAG.forEachIndexed { day, label ->
                DayToggle(label, day in alt, {
                    if (day != p.longRunDay) set(p.copy(altRunDays = if (day in alt) alt - day else (alt + day).sorted()))
                }, Modifier.weight(1f))
            }
        }
    }
    Label(stringResource(R.string.wiz_long_run_on))
    p.runDays.chunked(3).forEach { row ->
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            row.forEach { day -> Choice(DAY_LONG[day].replaceFirstChar { it.uppercase() }, p.longRunDay == day, { set(p.copy(longRunDay = day, altRunDays = p.altRunDays?.let { a -> (a + day).distinct().sorted() })) }, Modifier.weight(1f)) }
            repeat(3 - row.size) { Box(Modifier.weight(1f)) }
        }
    }
    DateField(stringResource(R.string.wiz_plan_start), p.startDate, minDate = Dates.today()) { it?.let { x -> set(p.copy(startDate = x)) } }
}

// ---------- step 4: preview ----------

private fun phaseColor(ph: Phase) = when (ph) {
    Phase.BASE -> C.Green
    Phase.BUILD -> C.Lime
    Phase.PEAK -> C.Orange
    Phase.TAPER, Phase.RECOVERY -> C.Dim
}

@Composable
private fun PreviewStep(profile: Profile, races: List<Race>) {
    // Building a long plan takes a moment on a slow phone: do it off the main thread.
    val result by androidx.compose.runtime.produceState<Result<Plan>?>(null, profile) {
        value = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
            runCatching { Generator.generatePlan(profile.copy(paceState = PaceStates.fromRecentRace(profile.recentRace)), GenerateOptions(lang = currentLang())) }
        }
    }
    val main = races.lastOrNull { it.priority == RacePriority.A } ?: races.lastOrNull()
    Overline(stringResource(R.string.wiz_your_plan), C.Lime)
    H1((main?.let { raceLabel(it.distance) } ?: stringResource(R.string.tab_plan)) + (main?.goalTimeSec?.let { " " + stringResource(R.string.wiz_in, Durations.formatDuration(it)) } ?: ""))
    val plan = result?.getOrNull()
    if (result == null) { Muted(stringResource(R.string.wiz_building)); return }
    if (plan == null) { Text(stringResource(R.string.wiz_build_failed), color = C.Red); return }
    val weeks = plan.weeks
    val peak = weeks.maxOf { it.targetKm }
    Muted(stringResource(R.string.wiz_summary, pluralStringResource(R.plurals.wiz_weeks_count, weeks.size, weeks.size), profile.altRunDays?.let { a -> listOf(profile.runDays.size, a.size).sorted().distinct().joinToString("–") } ?: profile.runDays.size, fmtNum(weeks.first().targetKm), fmtNum(peak)))
    races.filter { it.id != main?.id }.forEach { Muted(stringResource(R.string.wiz_race_line, if (it.priority == RacePriority.A) stringResource(R.string.race_kind_a) else stringResource(R.string.race_kind_b), raceLabel(it.distance), fmtDotYear(it.date))) }
    PlanBars(plan)
    Label(stringResource(R.string.wiz_week1))
    val first = plan.workouts.filter { Dates.mondayOf(it.date) == weeks.first().start }
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(C.Card)) {
        first.forEachIndexed { i, w ->
            if (i > 0) Divider()
            Row(Modifier.padding(horizontal = 16.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(DAY_TAG[Dates.weekday(w.date)], fontSize = 13.sp, color = C.Muted, modifier = Modifier.padding(end = 4.dp))
                Box(Modifier.width(4.dp).height(24.dp).clip(RoundedCornerShape(2.dp)).background(typeColor(w.type)))
                Text(w.title, fontSize = 15.sp, color = C.Text, modifier = Modifier.weight(1f), maxLines = 1)
                Text(fmtKm(w.plannedKm), fontSize = 14.sp, color = C.Muted)
            }
        }
    }
}

/** Weekly kilometres of a plan as bars coloured by phase. */
@Composable
fun PlanBars(plan: Plan, current: Int? = null) {
    val peak = plan.weeks.maxOf { it.targetKm }.coerceAtLeast(1.0)
    RrCard {
        Label(stringResource(R.string.wiz_weekly_km))
        Row(Modifier.fillMaxWidth().height(96.dp), horizontalArrangement = Arrangement.spacedBy(3.dp), verticalAlignment = Alignment.Bottom) {
            plan.weeks.forEach { w ->
                val c = phaseColor(w.phase)
                Box(
                    Modifier.weight(1f).fillMaxHeight((w.targetKm / peak).toFloat().coerceIn(0.05f, 1f))
                        .clip(RoundedCornerShape(topStart = 3.dp, topEnd = 3.dp))
                        .background(if (w.deload) c.copy(alpha = 0.45f) else c)
                        .then(if (current == w.index) Modifier.border(2.dp, C.Text, RoundedCornerShape(topStart = 3.dp, topEnd = 3.dp)) else Modifier),
                )
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            plan.weeks.map { it.phase }.distinct().forEach { ph ->
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Dot(phaseColor(ph), 8.dp); Text(phaseLabel(ph), fontSize = 12.sp, color = C.Muted)
                }
            }
        }
    }
}

// ---------- fields ----------

@Composable
fun TextInput(label: String, value: String, onChange: (String) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Label(label)
        BasicTextField(
            value, onChange, singleLine = true,
            textStyle = TextStyle(color = C.Text, fontSize = 16.sp),
            cursorBrush = SolidColor(C.Lime),
            modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(C.Card).border(1.dp, C.Line, RoundedCornerShape(12.dp)).padding(horizontal = 14.dp, vertical = 14.dp),
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DateField(label: String, value: IsoDate?, minDate: IsoDate, onChange: (IsoDate?) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Label(label)
        Row(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(C.Card).border(1.dp, C.Line, RoundedCornerShape(12.dp))
                .clickable { open = true }.padding(horizontal = 14.dp, vertical = 14.dp),
        ) {
            Text(value?.let { "${fmtDotYear(it)} · ${DAY_LONG[Dates.weekday(it)]}" } ?: stringResource(R.string.wiz_pick_date), fontSize = 16.sp, color = if (value == null) C.Muted else C.Text)
        }
    }
    if (open) {
        val minMs = LocalDate.parse(minDate).atStartOfDay().toInstant(ZoneOffset.UTC).toEpochMilli()
        val state = rememberDatePickerState(
            initialSelectedDateMillis = value?.let { LocalDate.parse(it).atStartOfDay().toInstant(ZoneOffset.UTC).toEpochMilli() },
            selectableDates = object : SelectableDates {
                override fun isSelectableDate(utcTimeMillis: Long) = utcTimeMillis >= minMs
            },
        )
        DatePickerDialog(
            onDismissRequest = { open = false },
            confirmButton = {
                TextButton(onClick = {
                    state.selectedDateMillis?.let { onChange(Instant.ofEpochMilli(it).atZone(ZoneOffset.UTC).toLocalDate().toString()) }
                    open = false
                }) { Text("OK") }
            },
            dismissButton = { TextButton(onClick = { open = false }) { Text(stringResource(R.string.common_cancel)) } },
        ) { DatePicker(state) }
    }
}
