package com.dlaczny.runningrhythms.ui

import com.dlaczny.runningrhythms.currentLang

import androidx.compose.ui.res.stringResource
import com.dlaczny.runningrhythms.R

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.dlaczny.runningrhythms.domain.Alternatives
import com.dlaczny.runningrhythms.domain.Dates
import com.dlaczny.runningrhythms.domain.Durations
import com.dlaczny.runningrhythms.domain.Plan
import com.dlaczny.runningrhythms.domain.Workout

/** Whether [w] can be replaced or shortened: a future workout, not done, not a race. */
fun canSwap(w: Workout): Boolean = w.raceId == null && w.completedActivityId == null && w.date >= Dates.today()

/**
 * "Replace": two or three alternatives for [w], each with what it would be. A long run has no
 * substitutes, only shorter versions. Choosing one replaces the workout in the plan (the day stays)
 * and is written to the change log, so it can be undone.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SwapSheet(w: Workout, plan: Plan, model: AppModel, busy: String?, onDismiss: () -> Unit) {
    val options = remember(w, plan.paces) { Alternatives.options(w, plan.paces, plan.profile.longRunDay, currentLang()) }
    var picked by rememberSaveable(w.id) { mutableStateOf<String?>(null) }
    val long = !options.replaceAllowed && w.raceId == null
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true), containerColor = C.Card) {
        Column(
            Modifier.padding(horizontal = 20.dp).padding(bottom = 20.dp).navigationBarsPadding().verticalScroll(rememberScrollState()),
            verticalArrangement = Gap,
        ) {
            Text(if (long) stringResource(R.string.swap_shorten_title, w.title) else stringResource(R.string.swap_replace_title, w.title), fontSize = 17.sp, fontWeight = FontWeight.SemiBold, color = C.Text)
            Muted(stringResource(R.string.swap_now, fmtKm(w.plannedKm), Durations.formatDuration(w.estDurationSec)))
            if (options.alternatives.isEmpty()) Muted(options.note ?: stringResource(R.string.swap_none))
            options.alternatives.forEach { a ->
                ChoiceTile(picked == a.id, { picked = a.id }) {
                    Text(a.label, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = C.Text)
                    Text("${a.workout.title} · ${fmtKm(a.workout.plannedKm)} · " + stringResource(R.string.common_approx, Durations.formatDuration(a.workout.estDurationSec)), fontSize = 13.sp, color = C.Muted)
                }
            }
            options.alternatives.firstOrNull { it.id == picked }?.let { Muted(it.workout.description) }
            if (long) Muted(stringResource(R.string.swap_long_hint))
            if (options.alternatives.isNotEmpty()) {
                PrimaryButton(if (long) stringResource(R.string.swap_btn_shorten) else stringResource(R.string.swap_btn_replace), { picked?.let { model.swapWorkout(w, it); onDismiss() } }, enabled = picked != null && busy == null)
                Muted(stringResource(R.string.swap_note))
            }
        }
    }
}
