package com.dlaczny.runningrhythms.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.sp
import com.dlaczny.runningrhythms.R
import com.dlaczny.runningrhythms.currentLang
import com.dlaczny.runningrhythms.domain.Activity
import com.dlaczny.runningrhythms.domain.Athlete
import com.dlaczny.runningrhythms.domain.InsightStatus
import com.dlaczny.runningrhythms.domain.InsightsState
import com.dlaczny.runningrhythms.domain.PaceInsights
import com.dlaczny.runningrhythms.domain.PaceOffer
import com.dlaczny.runningrhythms.domain.Plan

/** Pace Insights: do the planned paces still fit? Shows an offer only when several runs, heart rate and pace agree. */
@Composable
fun PaceInsightsCard(
    plan: Plan, activities: List<Activity>, athlete: Athlete?, state: InsightsState, today: String,
    onAccept: (PaceOffer) -> Unit, onDecline: (PaceOffer, String) -> Unit,
) {
    val report = remember(plan, activities, athlete, state) { PaceInsights.evaluate(plan, activities, state, today, currentLang(), athlete) }
    var declining by remember { mutableStateOf<PaceOffer?>(null) }
    RrCard {
        Label(stringResource(R.string.pi_title), C.Text)
        val label = when (report.combined) {
            InsightStatus.AHEAD -> R.string.pi_ahead
            InsightStatus.REVIEW -> R.string.pi_review
            InsightStatus.ON_POINT -> R.string.pi_on_point
            InsightStatus.VARIABLE -> R.string.pi_variable
            InsightStatus.HOLD -> R.string.pi_hold
            InsightStatus.MONITORING -> R.string.pi_monitoring
        }
        Text(stringResource(label), fontSize = 15.sp, color = if (report.combined == InsightStatus.ON_POINT) C.Lime else C.Text)
        report.sources.forEach { src ->
            Muted(src.text)
            src.offer?.let { o ->
                Column {
                    o.examples.forEach { e -> Muted("${stringResource(zoneRes(e.zone))}: ${fmtPaceSec(e.nowPace.toDouble())} \u2192 ${fmtPaceSec(e.newPace.toDouble())}") }
                    Muted(stringResource(R.string.pi_based_on))
                    o.evidence.forEach { Muted("\u2022 $it") }
                }
                TextButton(onClick = { onAccept(o) }) { Text(stringResource(R.string.pi_accept), color = C.Lime) }
                TextButton(onClick = { declining = o }) { Text(stringResource(R.string.pi_decline), color = C.Muted) }
            }
        }
    }
    declining?.let { o ->
        val reasons = listOf("too_hard" to R.string.pi_r_too_hard, "too_easy" to R.string.pi_r_too_easy, "dont_trust" to R.string.pi_r_dont_trust, "recording_issue" to R.string.pi_r_recording, "overtraining_worry" to R.string.pi_r_overtraining, "other" to R.string.pi_r_other)
        AlertDialog(
            onDismissRequest = { declining = null },
            title = { Text(stringResource(R.string.pi_decline_why)) },
            text = { Column { reasons.forEach { (code, res) -> TextButton(onClick = { onDecline(o, code); declining = null }) { Text(stringResource(res)) } } } },
            confirmButton = { TextButton(onClick = { declining = null }) { Text(stringResource(R.string.common_cancel)) } },
        )
    }
}

/** Offers new paces after a race or time trial that went better than the plan expected; empty when there is no such result. */
@Composable
fun RaceOfferCard(model: AppModel, busy: String?) {
    val offer by model.raceOffer.collectAsState()
    offer?.let { o ->
        RrCard {
            Label(stringResource(R.string.race_offer_title), C.Text)
            Muted(o.text)
            Column { o.examples.forEach { e -> Muted("${stringResource(zoneRes(e.zone))}: ${fmtPaceSec(e.nowPace.toDouble())} \u2192 ${fmtPaceSec(e.newPace.toDouble())}") } }
            TextButton(onClick = { model.acceptRaceOffer(o) }, enabled = busy == null) { Text(stringResource(R.string.pi_accept), color = C.Lime) }
            TextButton(onClick = { model.declineRaceOffer(o) }, enabled = busy == null) { Text(stringResource(R.string.pi_decline), color = C.Muted) }
        }
    }
}

private fun zoneRes(z: com.dlaczny.runningrhythms.domain.PaceZone) = when (z) {
    com.dlaczny.runningrhythms.domain.PaceZone.EASY -> R.string.zone2_name
    com.dlaczny.runningrhythms.domain.PaceZone.MARATHON, com.dlaczny.runningrhythms.domain.PaceZone.HALF -> R.string.zone3_name
    com.dlaczny.runningrhythms.domain.PaceZone.THRESHOLD -> R.string.zone4_name
    else -> R.string.zone5_name
}
