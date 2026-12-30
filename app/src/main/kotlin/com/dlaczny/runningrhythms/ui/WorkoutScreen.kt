package com.dlaczny.runningrhythms.ui

import com.dlaczny.runningrhythms.currentLang

import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.res.pluralStringResource
import com.dlaczny.runningrhythms.R
import com.dlaczny.runningrhythms.StravaTitle
import com.dlaczny.runningrhythms.Txt

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.dlaczny.runningrhythms.domain.Activity
import com.dlaczny.runningrhythms.domain.Alternatives
import com.dlaczny.runningrhythms.domain.Dates
import com.dlaczny.runningrhythms.domain.Durations
import com.dlaczny.runningrhythms.domain.RepeatStep
import com.dlaczny.runningrhythms.domain.SimpleStep
import com.dlaczny.runningrhythms.domain.SimpleStepKind
import com.dlaczny.runningrhythms.domain.Workout

private fun kindLabel(k: SimpleStepKind) = when (k) {
    SimpleStepKind.WARMUP -> Txt.s(R.string.kind_warmup)
    SimpleStepKind.COOLDOWN -> Txt.s(R.string.kind_cooldown)
    SimpleStepKind.RUN -> Txt.s(R.string.kind_run)
    SimpleStepKind.RECOVERY -> Txt.s(R.string.kind_recovery)
    SimpleStepKind.REST -> Txt.s(R.string.kind_rest)
}

private fun stepSize(s: SimpleStep): String = when {
    s.untilLap == true -> Txt.s(R.string.step_until_lap)
    s.distanceM != null -> if (s.distanceM!! >= 1000) fmtKm(s.distanceM!! / 1000) else "${s.distanceM!!.toLong()} m"
    s.timeSec != null -> if (s.timeSec!! < 60) "${s.timeSec!!.toInt()} s" else Durations.formatDuration(s.timeSec!!)
    else -> ""
}

@Composable
private fun StepRow(s: SimpleStep, color: Color) {
    Row(Modifier.fillMaxWidth().padding(vertical = 10.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Box(Modifier.width(4.dp).height(36.dp).clip(RoundedCornerShape(2.dp)).background(color))
        Column(Modifier.weight(1f)) {
            Text(kindLabel(s.kind) + if (s.kind == SimpleStepKind.RUN && s.untilLap != true) " ${stepSize(s)}" else "", fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = C.Text)
            s.note?.let { Text(it, fontSize = 13.sp, color = C.Muted) }
        }
        Column(horizontalAlignment = Alignment.End) {
            if (s.kind != SimpleStepKind.RUN || s.untilLap == true) Text(stepSize(s), fontSize = 14.sp, color = C.Text, textAlign = TextAlign.End)
            s.pace?.takeIf { s.kind != SimpleStepKind.REST }?.let { Text(fmtPace(it), fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = C.Text) }
        }
    }
}

/** The hill to look for on a map before a workout with uphill reps. */
@Composable
private fun HillCard(h: com.dlaczny.runningrhythms.domain.HillAdvice) {
    Label(stringResource(R.string.wk_hill))
    RrCard {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            StatTile(stringResource(R.string.wk_hill_grade), "${h.gradeMin}–${h.gradeMax}%", Modifier.weight(1f), C.Card2)
            StatTile(stringResource(R.string.wk_hill_length), "min. ${h.minLengthM} m", Modifier.weight(1.4f), C.Card2)
        }
        val rep = h.repSec?.let { "$it\u00a0s" } ?: "${h.repM}\u00a0m"
        Body(stringResource(R.string.wk_hill_text, rep, h.idealLengthM, h.climbMinM, h.climbMaxM))
        Muted(stringResource(R.string.wk_hill_note))
    }
}

/** The shoes the AI recommends for this kind of run, with its reason. */
@Composable
private fun ShoeAdvice(advised: List<Pair<com.dlaczny.runningrhythms.domain.Shoe, com.dlaczny.runningrhythms.domain.ShoeRecommendation>>) {
    Label(stringResource(R.string.wk_shoes))
    RrCard {
        advised.forEach { (shoe, advice) ->
            Text(shoe.name, fontSize = 16.sp, fontWeight = FontWeight.SemiBold, color = C.Text)
            Body(advice.reason, size = 14.sp)
        }
    }
}

/** One workout: its steps with paces, why it is in the plan, and sending it to the watch. */
@Composable
fun WorkoutScreen(w: Workout, activity: Activity?, garmin: GarminState, model: AppModel, busy: String?, onBack: () -> Unit) {
    val color = typeColor(w.type)
    val dim = color.copy(alpha = 0.45f)
    Screen(
        onBack = onBack,
        bottom = {
            if (activity == null) {
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    SecondaryButton(if (w.skipped != null) stringResource(R.string.common_restore) else stringResource(R.string.common_skip), { model.setSkipped(w, w.skipped == null) }, Modifier.weight(1f), enabled = busy == null)
                    if (garmin.signedIn) {
                        val stale = com.dlaczny.runningrhythms.domain.Watch.state(w) == com.dlaczny.runningrhythms.domain.WatchState.OUTDATED
                        PrimaryButton(
                            busy ?: when { w.garmin == null -> stringResource(R.string.wk_send); stale -> stringResource(R.string.wk_resend); else -> stringResource(R.string.wk_send_again) },
                            { model.push(w) }, Modifier.weight(1.6f), enabled = busy == null && w.skipped == null,
                        )
                    }
                }
            }
        },
    ) {
        Overline("${typeLabel(w.type)} · ${fmtDayDot(w.date)}", typeLight(w.type))
        H1(w.title)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            StatTile(stringResource(R.string.common_distance), fmtKm(w.plannedKm), Modifier.weight(1f))
            StatTile(stringResource(R.string.wk_time), stringResource(R.string.common_approx, Durations.formatDuration(w.estDurationSec)), Modifier.weight(1f))
            mainPace(w)?.let { StatTile(stringResource(R.string.wk_pace), it.removeSuffix("/km"), Modifier.weight(1f)) }
        }

        val plan by model.plan.collectAsState()
        val recent by model.recentChanges.collectAsState()
        var swapping by remember(w.id) { mutableStateOf(false) }
        val swapped = recent.firstOrNull()?.takeIf { !it.undone && it.author == "user" && it.summary.startsWith(stringResource(R.string.log_swap_prefix, w.date)) }
        if (canSwap(w) && w.skipped == null && plan != null) {
            val long = Alternatives.isLongRun(w, plan?.profile?.longRunDay)
            SecondaryButton(if (long) stringResource(R.string.wk_shorten) else stringResource(R.string.wk_replace), { swapping = true }, enabled = busy == null, height = 48.dp)
        }
        if (swapping) plan?.let { SwapSheet(w, it, model, busy) { swapping = false } }
        if (swapped != null) {
            RrCard {
                Text(swapped.summary, fontSize = 14.sp, color = C.Text)
                TextButton({ model.undoChange(swapped.id) }, enabled = busy == null) { Text(stringResource(R.string.common_undo), color = C.Orange) }
            }
        }

        if (activity != null) {
            RrCard(color = Color(0xFF1E3A2B)) {
                Text(stringResource(R.string.wk_done), fontSize = 16.sp, fontWeight = FontWeight.SemiBold, color = C.GreenText)
                Text(
                    stringResource(R.string.wk_activity, activity.name, fmtKm(Math.round(activity.distanceM / 100) / 10.0), Durations.formatDuration(activity.durationSec)) +
                        (if (activity.distanceM > 0) ", ${fmtPaceSec(activity.durationSec / (activity.distanceM / 1000))}" else "") +
                        (activity.avgHr?.let { ", " + stringResource(R.string.wk_hr, it.toInt()) } ?: ""),
                    fontSize = 14.sp, color = C.Text,
                )
            }
            val context = LocalContext.current
            val notifications by model.notifications.collectAsState()
            if (notifications.stravaTitle && remember { StravaTitle.installed(context) }) {
                SecondaryButton(stringResource(R.string.strava_button), { StravaTitle.copyAndOpen(context, w.title) }, height = 48.dp)
            }
        }

        if (activity != null) {
            val c = remember(w, activity) { com.dlaczny.runningrhythms.domain.Compare.compare(w, activity, currentLang()) }
            Label(stringResource(R.string.wk_compare))
            RrCard {
                Body(c.summary)
                c.stepsNote?.let { Muted(it) }
                if (c.steps.isNotEmpty()) {
                    Spacer(Modifier.height(6.dp))
                    c.steps.forEach { r ->
                        val col = when (r.verdict) { "ok" -> C.GreenText; "fast", "slow" -> C.Orange; else -> C.Muted }
                        Row(Modifier.fillMaxWidth().padding(vertical = 3.dp), horizontalArrangement = Arrangement.SpaceBetween) {
                            Column(Modifier.weight(1f)) {
                                Text(r.label, fontSize = 14.sp, color = C.Text)
                                r.targetPace?.let { Text(stringResource(R.string.wk_plan_pace, fmtPace(it)), fontSize = 12.sp, color = C.Muted) }
                            }
                            Column(horizontalAlignment = Alignment.End) {
                                Text(r.actualPace?.let { fmtPaceSec(it) } ?: Durations.formatDuration(r.actualSec), fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = col)
                                r.offBySec?.let { Text(if (it < 0) stringResource(R.string.wk_faster, -it) else stringResource(R.string.wk_slower, it), fontSize = 12.sp, color = col) }
                            }
                        }
                    }
                }
            }
        }

        if (activity == null) plan?.let { p -> remember(w, p) { com.dlaczny.runningrhythms.domain.Hills.advice(w, p) } }?.let { HillCard(it) }

        val shoes by model.shoes.collectAsState()
        if (activity == null) shoes.recommendedFor(w.type).takeIf { it.isNotEmpty() }?.let { ShoeAdvice(it) }

        Label(stringResource(R.string.wk_steps))
        RrCard(padding = 12.dp) {
            StepBars(w, 28.dp, onTint = false)
            w.steps.forEach { s ->
                when (s) {
                    is SimpleStep -> StepRow(s, if (s.kind == SimpleStepKind.RUN) color else dim)
                    is RepeatStep -> Column(
                        Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).border(1.dp, C.Line, RoundedCornerShape(14.dp)).padding(horizontal = 12.dp, vertical = 6.dp),
                    ) {
                        Text(pluralStringResource(R.plurals.repeat_times, s.times, s.times), fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = C.Muted, modifier = Modifier.padding(top = 6.dp))
                        s.steps.forEach { StepRow(it, if (it.kind == SimpleStepKind.RUN) color else dim) }
                    }
                }
            }
        }

        if (w.description.isNotBlank()) {
            Label(stringResource(R.string.wk_why))
            Body(w.description, C.Text.copy(alpha = 0.9f))
        }

        NoteCard(w, model, busy)

        when {
            activity != null -> {}
            !garmin.signedIn -> Muted(stringResource(R.string.wk_connect_hint))
            w.garmin != null -> RrCard {
                val moved = w.garmin?.scheduledDate != w.date
                val stale = com.dlaczny.runningrhythms.domain.Watch.state(w) == com.dlaczny.runningrhythms.domain.WatchState.OUTDATED
                Text(
                    if (moved) stringResource(R.string.wk_stale, fmtDayDot(w.garmin!!.scheduledDate), fmtDayDot(w.date))
                    else if (stale) stringResource(R.string.wk_outdated)
                    else stringResource(R.string.wk_on_watch, fmtDayDot(w.date)),
                    fontSize = 14.sp, color = if (stale) C.Orange else C.GreenText,
                )
                // While the coming days are sent by themselves it would only come back; skipping takes it off.
                val watch by model.watch.collectAsState()
                if (!watch.autoSend) TextButton({ model.removeFromGarmin(w) }, enabled = busy == null) { Text(stringResource(R.string.wk_remove), color = C.Red) }
            }
            else -> Muted(stringResource(R.string.wk_will_go))
        }
        if (w.skipped != null) Muted(stringResource(R.string.wk_is_skipped))
        if (Dates.daysBetween(Dates.today(), w.date) < 0 && activity == null && w.skipped == null) Muted(stringResource(R.string.wk_no_run))
    }
}
