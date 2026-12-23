package com.dlaczny.runningrhythms.ui

import com.dlaczny.runningrhythms.R
import com.dlaczny.runningrhythms.Txt

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.dlaczny.runningrhythms.domain.Durations
import com.dlaczny.runningrhythms.domain.PaceZone
import com.dlaczny.runningrhythms.domain.RepeatStep
import com.dlaczny.runningrhythms.domain.SimpleStep
import com.dlaczny.runningrhythms.domain.SimpleStepKind
import com.dlaczny.runningrhythms.domain.Step
import com.dlaczny.runningrhythms.domain.Workout

/** How hard a step is, 0..1, for the bar picture of a workout. */
private fun intensity(s: SimpleStep): Float = when (s.kind) {
    SimpleStepKind.WARMUP, SimpleStepKind.COOLDOWN -> 0.32f
    SimpleStepKind.RECOVERY -> 0.25f
    SimpleStepKind.REST -> 0.15f
    SimpleStepKind.RUN -> when (s.zone) {
        PaceZone.EASY -> 0.45f
        PaceZone.MARATHON -> 0.6f
        PaceZone.HALF -> 0.66f
        PaceZone.THRESHOLD -> 0.75f
        PaceZone.TEN_K -> 0.82f
        PaceZone.FIVE_K -> 0.88f
        PaceZone.INTERVAL -> 0.95f
        PaceZone.REP -> 1f
        null -> 0.8f
    }
}

/** Rough length of a step in seconds, so the bars are as wide as the step is long. */
private fun seconds(s: SimpleStep): Double = s.timeSec
    ?: s.distanceM?.let { m -> m / 1000 * (s.pace?.let { (it.fast + it.slow) / 2.0 } ?: 330.0) }
    ?: 120.0

fun flatSteps(steps: List<Step>): List<SimpleStep> = steps.flatMap { s ->
    when (s) {
        is SimpleStep -> listOf(s)
        is RepeatStep -> (1..s.times).flatMap { s.steps }
    }
}

/** The workout as bars: width is time, height is effort, like the mockup's start card. */
@Composable
fun StepBars(w: Workout, height: Dp = 36.dp, onTint: Boolean = true) {
    val flat = flatSteps(w.steps)
    if (flat.isEmpty()) return
    val color = typeColor(w.type)
    val dim = lerp(color, if (onTint) typeTint(w.type) else C.Card, 0.55f)
    Row(Modifier.fillMaxWidth().height(height), horizontalArrangement = Arrangement.spacedBy(3.dp), verticalAlignment = Alignment.Bottom) {
        flat.forEach { s ->
            val i = intensity(s)
            Box(
                Modifier.weight(seconds(s).toFloat().coerceAtLeast(20f)).fillMaxHeight(i)
                    .clip(RoundedCornerShape(3.dp)).background(if (i >= 0.55f) color else dim),
            )
        }
    }
}

private fun size(s: SimpleStep): String = when {
    s.untilLap == true -> Txt.s(R.string.step_until_lap)
    s.distanceM != null -> if (s.distanceM!! >= 1000) fmtKm(s.distanceM!! / 1000) else "${s.distanceM!!.toLong()} m"
    s.timeSec != null -> Durations.formatDuration(s.timeSec!!).let { if (s.timeSec!! < 60) "${s.timeSec!!.toInt()} s" else it }
    else -> ""
}

private fun simple(s: SimpleStep): String {
    val pace = s.pace?.takeIf { s.kind == SimpleStepKind.RUN }?.let { fmtPace(it) }
    val untilLap = s.untilLap == true
    return when (s.kind) {
        SimpleStepKind.WARMUP -> if (untilLap) Txt.s(R.string.sum_warmup_plain) else Txt.s(R.string.sum_warmup, size(s))
        SimpleStepKind.COOLDOWN -> if (untilLap) Txt.s(R.string.sum_cooldown_plain) else Txt.s(R.string.sum_cooldown, size(s))
        SimpleStepKind.RECOVERY -> if (untilLap) Txt.s(R.string.sum_recovery_plain) else Txt.s(R.string.sum_recovery, size(s))
        SimpleStepKind.REST -> Txt.s(R.string.sum_rest, size(s))
        SimpleStepKind.RUN -> if (pace != null) Txt.s(R.string.sum_run_at, size(s), pace) else size(s)
    }
}

/** One line on what to run: "2 km warm-up, 8 × (400 m at 4:15/km, 90 s jog), 1.5 km cool-down". */
fun stepSummary(w: Workout): String = w.steps.joinToString(", ") { s ->
    when (s) {
        is SimpleStep -> simple(s)
        is RepeatStep -> "${s.times} × (${s.steps.joinToString(", ") { simple(it) }})"
    }
}

/** The pace of the main part of the workout, such as "4:15/km" for intervals. */
fun mainPace(w: Workout): String? = flatSteps(w.steps)
    .filter { it.kind == SimpleStepKind.RUN && it.pace != null }
    .maxByOrNull { intensity(it) }?.pace?.let { fmtPace(it) }
