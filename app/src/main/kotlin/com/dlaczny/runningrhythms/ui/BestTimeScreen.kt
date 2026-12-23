package com.dlaczny.runningrhythms.ui

import android.Manifest
import android.app.TimePickerDialog
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.dlaczny.runningrhythms.BestTimeFinder
import com.dlaczny.runningrhythms.PhoneCalendar
import com.dlaczny.runningrhythms.R
import com.dlaczny.runningrhythms.Txt
import com.dlaczny.runningrhythms.currentLang
import com.dlaczny.runningrhythms.domain.BestTimeSettings
import com.dlaczny.runningrhythms.domain.BestTimes
import com.dlaczny.runningrhythms.domain.Dates
import com.dlaczny.runningrhythms.domain.Notifications
import com.dlaczny.runningrhythms.domain.PlaceMatch
import com.dlaczny.runningrhythms.domain.Plan
import java.time.LocalDateTime
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

/** One line about the suggested hour for the settings lists. */
@Composable
internal fun bestTimeSub(s: BestTimeSettings): String = when {
    !s.enabled -> stringResource(R.string.bt_sub_off)
    !s.active -> stringResource(R.string.bt_sub_setup)
    else -> stringResource(R.string.bt_sub_on) + (s.place?.let { " · " + it.name } ?: "")
}

/** What the suggested hour for a run is based on, with the suggestion for the next workout on top. */
@Composable
fun BestTimeScreen(plan: Plan?, model: AppModel, finder: BestTimeFinder, onBack: () -> Unit) {
    val all by model.notifications.collectAsState()
    val s = all.bestTime
    val context = LocalContext.current
    var recheck by remember { mutableIntStateOf(0) }
    val allowed = remember(recheck) { finder.calendarAllowed() }
    val calendars by calendarsOf(finder, allowed)
    LaunchedEffect(Unit) { model.reloadNotifications() }

    fun change(n: BestTimeSettings) { if (n.problem() == null) model.setNotifications(all.copy(bestTime = n)) }
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { recheck++ }
    fun pickTime(current: String, done: (String) -> Unit) {
        val t = Notifications.parseTime(current)
        TimePickerDialog(context, { _, h, m -> done("%02d:%02d".format(h, m)) }, t?.hour ?: 6, t?.minute ?: 0, true).show()
    }

    Screen(title = stringResource(R.string.bt_title), onBack = onBack) {
        ListCard(listOf({ ListRow(stringResource(R.string.bt_enabled), stringResource(R.string.bt_enabled_sub)) { Toggle(s.enabled) { change(s.copy(enabled = it)) } } }))
        if (s.enabled) {
            if (s.active) Preview(plan, s, finder, allowed)
            PlaceCard(s, finder) { change(s.copy(place = it.place)) }
            ListCard(listOf(
                { ListRow(stringResource(R.string.bt_weather), stringResource(R.string.bt_weather_sub)) { Toggle(s.weather) { change(s.copy(weather = it)) } } },
                { ListRow(stringResource(R.string.bt_daylight), stringResource(R.string.bt_daylight_sub)) { Toggle(s.daylight) { change(s.copy(daylight = it)) } } },
                {
                    ListRow(stringResource(R.string.bt_calendar), stringResource(R.string.bt_calendar_sub)) {
                        Toggle(s.calendar) { on -> change(s.copy(calendar = on)); if (on && !allowed) ask.launch(Manifest.permission.READ_CALENDAR) }
                    }
                },
            ))
            if (s.calendar && !allowed) RrCard {
                Muted(stringResource(R.string.bt_calendar_blocked))
                SecondaryButton(stringResource(R.string.rem_open_system), onClick = {
                    context.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", context.packageName, null)))
                }, height = 44.dp)
            }
            if (s.calendar && calendars.isNotEmpty()) {
                Label(stringResource(R.string.bt_which))
                ListCard(calendars.map { c ->
                    {
                        val chosen = s.calendarIds ?: calendars.filter { it.visible }.map { it.id }
                        ListRow(c.name) {
                            // The last one stays on: with none left there would be nothing to look at.
                            Toggle(c.id in chosen) { on -> val ids = if (on) chosen + c.id else chosen - c.id; if (ids.isNotEmpty()) change(s.copy(calendarIds = ids)) }
                        }
                    }
                })
            }
            Label(stringResource(R.string.bt_hours))
            ListCard(listOf(
                { ListRow(stringResource(R.string.bt_from), s.from, onClick = { pickTime(s.from) { change(s.copy(from = it)) } }) },
                { ListRow(stringResource(R.string.bt_to), s.to, onClick = { pickTime(s.to) { change(s.copy(to = it)) } }) },
            ))
            if (s.weather) Stepper(stringResource(R.string.bt_heat), s.heatFromC.toDouble(), 1.0, "°C", { change(s.copy(heatFromC = it.toInt())) }, min = 10.0, max = 45.0)
            if (s.calendar) Stepper(stringResource(R.string.bt_margin), s.marginMin.toDouble(), 5.0, "min", { change(s.copy(marginMin = it.toInt())) }, min = 0.0, max = 120.0)
        }
        Muted(stringResource(R.string.bt_credit))
    }
}

@Composable
private fun calendarsOf(finder: BestTimeFinder, allowed: Boolean) =
    androidx.compose.runtime.produceState(emptyList<PhoneCalendar>(), allowed) { value = finder.calendars() }

/** The suggestion for the next workout, as the notification will put it. */
@Composable
private fun Preview(plan: Plan?, s: BestTimeSettings, finder: BestTimeFinder, allowed: Boolean) {
    val today = Dates.today()
    val w = plan?.workouts?.filter { it.date >= today && it.date <= Dates.addDays(today, 2) && it.skipped == null && it.completedActivityId == null && it.raceId == null }?.minByOrNull { it.date }
    var text by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(w?.id, w?.date, s, allowed) {
        text = null
        if (w == null) return@LaunchedEffect
        val r = finder.find(w.date, w.estDurationSec, s, LocalDateTime.now().takeIf { w.date == today })
        text = listOfNotNull(
            r.best?.let { BestTimes.text(it, currentLang()) } ?: Txt.s(R.string.bt_preview_nothing),
            if (r.weatherMissing) Txt.s(R.string.bt_no_weather) else null,
        ).joinToString(" ")
    }
    RrCard {
        Label(stringResource(R.string.bt_preview))
        if (w == null) Muted(stringResource(R.string.bt_preview_none))
        else {
            Muted(fmtDayDot(w.date) + " · " + w.title)
            Body(text ?: stringResource(R.string.bt_preview_loading))
        }
    }
}

@Composable
private fun PlaceCard(s: BestTimeSettings, finder: BestTimeFinder, onPick: (PlaceMatch) -> Unit) {
    val scope = rememberCoroutineScope()
    var editing by remember { mutableStateOf(false) }
    var query by remember { mutableStateOf("") }
    var found by remember { mutableStateOf(emptyList<PlaceMatch>()) }
    var note by remember { mutableStateOf<Int?>(null) }
    fun search() {
        if (query.isBlank()) return
        scope.launch {
            note = null
            found = try { finder.places(query).also { if (it.isEmpty()) note = R.string.bt_place_nothing } } catch (e: CancellationException) { throw e } catch (_: Exception) { note = R.string.bt_place_failed; emptyList() }
        }
    }
    if (s.place != null && !editing) {
        ListCard(listOf({ ListRow(stringResource(R.string.bt_place), s.place!!.name, onClick = { editing = true }) }))
        return
    }
    RrCard {
        Label(stringResource(R.string.bt_place))
        BasicTextField(
            query, { query = it }, singleLine = true,
            textStyle = TextStyle(color = C.Text, fontSize = 16.sp), cursorBrush = SolidColor(C.Lime),
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search), keyboardActions = KeyboardActions(onSearch = { search() }),
            modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(C.Bg).border(1.dp, C.Line, RoundedCornerShape(12.dp)).padding(12.dp),
        )
        SecondaryButton(stringResource(R.string.bt_place_search), onClick = { search() }, height = 44.dp)
        note?.let { Muted(stringResource(it)) }
        if (found.isEmpty()) Muted(stringResource(R.string.bt_place_hint))
    }
    if (found.isNotEmpty()) ListCard(found.map { p -> { ListRow(p.label, onClick = { onPick(p); editing = false; found = emptyList(); query = "" }) } })
}
