package com.dlaczny.runningrhythms.ui

import android.content.Intent
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.dlaczny.runningrhythms.R
import com.dlaczny.runningrhythms.currentLang
import com.dlaczny.runningrhythms.domain.Dates
import com.dlaczny.runningrhythms.domain.Equipment
import com.dlaczny.runningrhythms.domain.Exercise
import com.dlaczny.runningrhythms.domain.ExerciseDef
import com.dlaczny.runningrhythms.domain.Exercises
import com.dlaczny.runningrhythms.domain.Plan
import com.dlaczny.runningrhythms.domain.Strength
import com.dlaczny.runningrhythms.domain.SupportKind
import com.dlaczny.runningrhythms.domain.SupportSession
import com.dlaczny.runningrhythms.domain.SupportSettings
import com.dlaczny.runningrhythms.domain.label
import com.dlaczny.runningrhythms.domain.motion.Motions

@Composable
fun kindLabel(k: SupportKind) = stringResource(if (k == SupportKind.STRENGTH) R.string.support_strength else R.string.support_mobility)

/** "20 min · 6 exercises" */
@Composable
fun supportSummary(s: SupportSession) =
    stringResource(R.string.support_minutes, s.minutes) + " · " + pluralStringResource(R.plurals.support_exercises, s.exercises.size, s.exercises.size)

/** One strength or mobility session: its exercises with their animations, and one exercise in detail. */
@Composable
fun SupportSessionScreen(session: SupportSession, plan: Plan, model: AppModel, busy: String?, onBack: () -> Unit) {
    var open by rememberSaveable(session.id) { mutableStateOf<Int?>(null) }
    val index = open?.takeIf { it in session.exercises.indices }
    if (index != null) {
        BackHandler { open = null }
        SessionExercise(session, index, plan.profile.support ?: SupportSettings(), model, busy, onIndex = { open = it }, onBack = { open = null })
        return
    }
    val lang = currentLang()
    val today = Dates.today()
    Screen(
        onBack = onBack,
        header = { Text(fmtDayDot(session.date).replaceFirstChar { it.uppercase() }, fontSize = 13.sp, color = C.Muted) },
        bottom = if (session.date > today) null else ({
            if (session.done) SecondaryButton(stringResource(R.string.support_not_done), { model.toggleSupportDone(session.id) }, enabled = busy == null)
            else PrimaryButton(stringResource(R.string.support_mark_done), { model.toggleSupportDone(session.id) }, enabled = busy == null)
        }),
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Overline(kindLabel(session.kind), C.Blue)
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                H1(session.title)
                if (session.done) Badge(stringResource(R.string.support_done))
            }
            Muted(supportSummary(session))
        }
        val oneWeight = plan.profile.support?.singleWeight == true
        val gear = session.exercises.mapNotNull { it.def?.needs?.takeIf { n -> n.isNotEmpty() } }
            .map { needs -> needs.firstOrNull { it in plan.profile.support?.equipment.orEmpty() } ?: needs.first() }.distinct()
        if (gear.isNotEmpty()) GearLine(gear)
        session.note?.let { RrCard { Body(it, size = 14.sp) } }
        session.exercises.forEachIndexed { i, e -> ExerciseRow(e, oneWeight) { if (e.def != null) open = i } }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun GearLine(gear: List<Equipment>) {
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        gear.forEach { q ->
            Row(Modifier.clip(RoundedCornerShape(999.dp)).background(C.Card).padding(start = 10.dp, end = 14.dp, top = 6.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                EquipmentIcon(q, C.Orange, 20.dp)
                Text(q.label(currentLang()), fontSize = 13.sp, color = C.Text)
            }
        }
    }
}

@Composable
private fun ExerciseRow(e: Exercise, oneWeight: Boolean, trailing: String? = null, onClick: () -> Unit) {
    val lang = currentLang()
    val def = e.def
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(C.Card).then(if (def != null) Modifier.clickable(onClick = onClick) else Modifier).padding(end = 16.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        val motion = remember(e.id, oneWeight) { Motions.of(e.id, oneWeight) }
        if (motion != null) ExerciseFigure(motion, e.name(lang), Modifier.width(124.dp), ground = C.Card) else Spacer(Modifier.width(4.dp))
        Column(Modifier.weight(1f).padding(vertical = 14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(e.name(lang), fontSize = 16.sp, lineHeight = 20.sp, fontWeight = FontWeight.SemiBold, color = C.Text)
            if (e.detail.isNotBlank()) Text(e.detail, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = C.Lime)
            def?.let { d -> Text(d.muscles.joinToString(", ") { it.label(lang) }, fontSize = 13.sp, lineHeight = 17.sp, color = C.Muted) }
        }
        if (trailing != null) Text(trailing, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = C.Lime)
        else if (def != null) Chevron(color = C.Muted, size = 14.dp)
    }
}

/** An exercise of a session, with the way to the next one and to alternatives. */
@Composable
private fun SessionExercise(session: SupportSession, index: Int, settings: SupportSettings, model: AppModel, busy: String?, onIndex: (Int) -> Unit, onBack: () -> Unit) {
    val e = session.exercises[index]
    val def = e.def ?: return
    val inSession = session.exercises.mapNotNull { it.id }.toSet()
    val canSwap = !session.done && session.date >= Dates.today()
    var swapping by rememberSaveable(session.id, index) { mutableStateOf(false) }
    // Exercises the AI wrote itself have no page of their own.
    val before = (index - 1 downTo 0).firstOrNull { session.exercises[it].def != null }
    val after = (index + 1..session.exercises.lastIndex).firstOrNull { session.exercises[it].def != null }
    key(e.id) {
        ExercisePage(
            def, e.detail, settings.singleWeight, stringResource(R.string.support_position, index + 1, session.exercises.size), onBack,
            bottom = {
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    SecondaryButton(stringResource(R.string.support_previous), { before?.let(onIndex) }, Modifier.weight(1f), enabled = before != null)
                    if (after != null) PrimaryButton(stringResource(R.string.support_next), { onIndex(after) }, Modifier.weight(1f))
                    else PrimaryButton(stringResource(R.string.support_to_list), onBack, Modifier.weight(1f))
                }
            },
        ) {
            if (canSwap) {
                if (!swapping) SecondaryButton(stringResource(R.string.support_swap), { swapping = true }, height = 48.dp)
                else {
                    Label(stringResource(R.string.support_swap_title))
                    Exercises.alternatives(def.id, settings.equipment).filter { it.id !in inSession }.forEach { a ->
                        ExerciseRow(Exercise(a.name(currentLang()), a.dose(currentLang()), a.id), settings.singleWeight, trailing = stringResource(R.string.support_choose)) { if (busy == null) { swapping = false; model.swapExercise(session.id, index, a.id) } }
                    }
                }
            }
        }
    }
}

/** An exercise large: animation, dose, muscles, how to do it and a video search. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ExercisePage(def: ExerciseDef, dose: String, oneWeight: Boolean, over: String, onBack: () -> Unit, bottom: (@Composable () -> Unit)? = null, extra: @Composable () -> Unit = {}) {
    val lang = currentLang()
    val context = LocalContext.current
    Screen(
        onBack = onBack,
        header = { Text(over, fontSize = 13.sp, color = C.Muted) },
        bottom = bottom?.let { { it() } },
    ) {
        var playing by rememberSaveable { mutableStateOf(true) }
        Motions.of(def.id, oneWeight)?.let { m ->
            Box(Modifier.fillMaxWidth().clip(RoundedCornerShape(24.dp)).background(C.Card).clickable(onClickLabel = stringResource(if (playing) R.string.support_pause else R.string.support_play)) { playing = !playing }) {
                ExerciseFigure(m, def.name(lang), Modifier.fillMaxWidth().padding(8.dp), playing = playing)
                if (!playing) Text(stringResource(R.string.support_paused), fontSize = 12.sp, color = C.Muted, modifier = Modifier.align(Alignment.TopEnd).padding(14.dp))
            }
        }
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            H1(def.name(lang), 26.sp)
            if (dose.isNotBlank()) Text(dose, style = Display, fontSize = 20.sp, color = C.Lime)
        }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            def.muscles.forEach { Badge(it.label(lang), C.Lime, androidx.compose.ui.graphics.Color(0xFF2B3316)) }
            if (def.needs.isNotEmpty()) Badge(def.needs.joinToString(" / ") { it.label(lang) }, C.Orange, androidx.compose.ui.graphics.Color(0xFF3A2C17))
        }
        RrCard {
            def.cues(lang, oneWeight).forEachIndexed { i, c ->
                Row(Modifier.padding(vertical = 4.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Box(Modifier.size(24.dp).clip(RoundedCornerShape(12.dp)).background(C.Card2), contentAlignment = Alignment.Center) { Text("${i + 1}", fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = C.Lime) }
                    Box(Modifier.weight(1f)) { Body(c) }
                }
            }
        }
        SecondaryButton(stringResource(R.string.support_video), {
            // The YouTube app opens the search when it is installed, the browser otherwise.
            runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(def.videoUrl(lang))).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
        }, height = 48.dp)
        extra()
    }
}

/** Strength & mobility settings: how much, how long, when, and what the runner has at home. */
@Composable
fun SupportSettingsScreen(plan: Plan?, model: AppModel, onLibrary: () -> Unit, onBack: () -> Unit) {
    val saved = plan?.profile?.support
    // Taps answer at once; the plan catches up behind them. A change by the AI replaces what is shown.
    var s by remember(saved) { mutableStateOf(saved ?: SupportSettings(enabled = false)) }
    fun change(n: SupportSettings) { s = n; model.setSupport(n) }
    val lang = currentLang()
    Screen(title = stringResource(R.string.support_title), onBack = onBack) {
        ListCard(listOf {
            ListRow(stringResource(R.string.support_in_plan), stringResource(R.string.support_in_plan_sub)) {
                Switch(
                    s.enabled, { change(s.copy(enabled = it)) }, enabled = plan != null,
                    colors = SwitchDefaults.colors(checkedTrackColor = C.Lime, checkedThumbColor = C.Bg),
                )
            }
        })
        if (s.enabled) {
            Label(stringResource(R.string.support_per_week))
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                val max = Strength.MAX_PER_WEEK.toDouble()
                Stepper(stringResource(R.string.support_strength), s.strengthPerWeek.toDouble(), 1.0, "×", { change(s.copy(strengthPerWeek = it.toInt())) }, 0.0, max)
                Stepper(stringResource(R.string.support_mobility), s.mobilityPerWeek.toDouble(), 1.0, "×", { change(s.copy(mobilityPerWeek = it.toInt())) }, 0.0, max)
                Stepper(stringResource(R.string.support_length), s.minutes.toDouble(), 5.0, "min", { change(s.copy(minutes = it.toInt())) }, Strength.MINUTES.first.toDouble(), Strength.MINUTES.last.toDouble())
            }
            Label(stringResource(R.string.support_days))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                for (d in 0..6) {
                    val on = d in s.days.orEmpty()
                    DayToggle(DAY_TAG[d], on, { change(s.copy(days = (if (on) s.days.orEmpty() - d else s.days.orEmpty() + d).sorted().ifEmpty { null })) }, Modifier.weight(1f))
                }
            }
            Muted(stringResource(R.string.support_days_hint))
        }
        Label(stringResource(R.string.support_gear))
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Equipment.entries.chunked(2).forEach { pair ->
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    pair.forEach { q ->
                        val on = q in s.equipment
                        GearTile(q, q.label(lang), on, Modifier.weight(1f)) { change(s.copy(equipment = (if (on) s.equipment - q else s.equipment + q).sorted())) }
                    }
                }
            }
        }
        Muted(stringResource(R.string.support_gear_hint))
        if (Equipment.DUMBBELLS in s.equipment || Equipment.KETTLEBELL in s.equipment) {
            Label(stringResource(R.string.support_weights))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Choice(stringResource(R.string.support_weights_one), s.singleWeight, { change(s.copy(singleWeight = true)) }, Modifier.weight(1f))
                Choice(stringResource(R.string.support_weights_pair), !s.singleWeight, { change(s.copy(singleWeight = false)) }, Modifier.weight(1f))
            }
        }
        ListCard(listOf {
            val n = SupportKind.entries.sumOf { Exercises.available(it, s.equipment).size }
            ListRow(stringResource(R.string.support_library), stringResource(R.string.support_library_sub, n, Exercises.all.size), onClick = onLibrary)
        })
    }
}

@Composable
private fun GearTile(q: Equipment, label: String, on: Boolean, modifier: Modifier, onClick: () -> Unit) {
    Row(
        modifier.height(64.dp).clip(RoundedCornerShape(14.dp)).background(C.Card)
            .border(if (on) 2.dp else 1.dp, if (on) C.Lime else C.Line, RoundedCornerShape(14.dp))
            .clickable(role = Role.Checkbox, onClick = onClick).semantics { selected = on }.padding(horizontal = 12.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        EquipmentIcon(q, if (on) C.Lime else C.Muted)
        Text(label, fontSize = 14.sp, lineHeight = 17.sp, color = if (on) C.Text else C.Muted, maxLines = 2, modifier = Modifier.weight(1f))
    }
}

/** Every exercise the app knows, with its animation; those the runner lacks equipment for say what they need. */
@Composable
fun ExerciseLibraryScreen(plan: Plan?, onBack: () -> Unit) {
    val have = plan?.profile?.support?.equipment.orEmpty()
    val oneWeight = plan?.profile?.support?.singleWeight == true
    val lang = currentLang()
    var open by rememberSaveable { mutableStateOf<String?>(null) }
    Exercises.find(open)?.let { d ->
        BackHandler { open = null }
        ExercisePage(d, d.dose(lang), oneWeight, kindLabel(d.kind), onBack = { open = null })
        return
    }
    Column(Modifier.fillMaxSize().background(C.Bg)) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            IconButton(stringResource(R.string.common_back), onBack) { Chevron(left = true) }
            H1(stringResource(R.string.support_library), 24.sp)
        }
        LazyVerticalGrid(
            GridCells.Adaptive(158.dp), Modifier.fillMaxSize().padding(horizontal = 20.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            SupportKind.entries.forEach { kind ->
                item(kind.name, span = { GridItemSpan(maxLineSpan) }) { Label(kindLabel(kind)) }
                items(Exercises.all.filter { it.kind == kind }, key = { it.id }) { d ->
                    val fits = d.fits(have)
                    Column(Modifier.fillMaxWidth().height(206.dp).clip(RoundedCornerShape(18.dp)).background(C.Card).clickable { open = d.id }) {
                        Motions.of(d.id, oneWeight)?.let { ExerciseFigure(it, d.name(lang), Modifier.fillMaxWidth()) }
                        Column(Modifier.padding(horizontal = 12.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(d.name(lang), fontSize = 14.sp, lineHeight = 17.sp, fontWeight = FontWeight.SemiBold, color = C.Text, maxLines = 2)
                            if (d.needs.isNotEmpty()) Text(d.needs.joinToString(" / ") { it.label(lang) }, fontSize = 12.sp, lineHeight = 15.sp, color = if (fits) C.Orange else C.Dim, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                }
            }
            item("end", span = { GridItemSpan(maxLineSpan) }) { Spacer(Modifier.height(16.dp)) }
        }
    }
}

/** A session in a list or on the start screen: a still figure, the title and what is in it. */
@Composable
fun SupportCard(s: SupportSession, plan: Plan, modifier: Modifier = Modifier, compact: Boolean = false, onClick: () -> Unit) {
    val lang = currentLang()
    val first = s.exercises.firstOrNull { it.def != null }
    val oneWeight = plan.profile.support?.singleWeight == true
    val motion = remember(first?.id, oneWeight) { Motions.of(first?.id, oneWeight) }
    Row(
        modifier.fillMaxWidth().clip(RoundedCornerShape(if (compact) 14.dp else 18.dp)).background(C.Card).clickable(onClick = onClick).padding(end = 14.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        if (motion != null) ExerciseFigure(motion, first!!.name(lang), Modifier.width(if (compact) 64.dp else 112.dp), playing = !compact)
        else Spacer(Modifier.width(2.dp))
        Column(Modifier.weight(1f).padding(vertical = if (compact) 8.dp else 14.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            if (!compact) Overline(kindLabel(s.kind) + " · " + stringResource(R.string.home_today_lc), C.Blue)
            Text(s.title, fontSize = if (compact) 14.sp else 18.sp, fontWeight = FontWeight.SemiBold, color = if (s.done) C.Muted else C.Text)
            Text(supportSummary(s), fontSize = 13.sp, color = C.Muted)
        }
        if (s.done) Badge("✓") else Chevron(color = C.Muted, size = 14.dp)
    }
}
