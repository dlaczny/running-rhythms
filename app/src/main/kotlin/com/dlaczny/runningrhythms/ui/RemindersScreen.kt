package com.dlaczny.runningrhythms.ui

import android.Manifest
import android.app.TimePickerDialog
import android.content.Intent
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.dlaczny.runningrhythms.R
import com.dlaczny.runningrhythms.domain.NotificationSettings
import com.dlaczny.runningrhythms.domain.Notifications
import com.dlaczny.runningrhythms.notify.Reminders

private val SHOE_KM = listOf(50, 100, 150, 200)

/** Every notification with its own switch and, where it comes at a fixed hour, its own time. */
@Composable
fun RemindersScreen(model: AppModel, onBack: () -> Unit, onBestTime: () -> Unit = {}) {
    val s by model.notifications.collectAsState()
    val context = LocalContext.current
    LaunchedEffect(Unit) { model.reloadNotifications() }
    var recheck by remember { mutableIntStateOf(0) }
    val allowed = remember(recheck) { Reminders.allowed(context) }
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { recheck++ }

    fun change(n: NotificationSettings) {
        model.setNotifications(n)
        if (n.anyEnabled && Build.VERSION.SDK_INT >= 33 && !Reminders.allowed(context)) ask.launch(Manifest.permission.POST_NOTIFICATIONS)
    }
    fun pickTime(current: String, done: (String) -> Unit) {
        val t = Notifications.parseTime(current)
        TimePickerDialog(context, { _, h, m -> done("%02d:%02d".format(h, m)) }, t?.hour ?: 7, t?.minute ?: 0, true).show()
    }

    Screen(title = stringResource(R.string.rem_title), onBack = onBack) {
        if (s.anyEnabled && !allowed) {
            RrCard {
                Muted(stringResource(R.string.rem_blocked))
                SecondaryButton(stringResource(R.string.rem_open_system), onClick = {
                    context.startActivity(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName))
                }, height = 44.dp)
            }
        }
        ReminderCard(stringResource(R.string.rem_workout), stringResource(R.string.rem_workout_sub), s.workoutEnabled, { change(s.copy(workoutEnabled = it)) },
            s.workoutTime, { pickTime(s.workoutTime) { change(s.copy(workoutTime = it)) } })
        ListCard(listOf({ ListRow(stringResource(R.string.bt_title), bestTimeSub(s.bestTime), onClick = onBestTime) }))
        ReminderCard(stringResource(R.string.rem_tomorrow), stringResource(R.string.rem_tomorrow_sub), s.tomorrowEnabled, { change(s.copy(tomorrowEnabled = it)) },
            s.tomorrowTime, { pickTime(s.tomorrowTime) { change(s.copy(tomorrowTime = it)) } })
        ReminderCard(stringResource(R.string.rem_done), stringResource(R.string.rem_done_sub), s.doneEnabled, { change(s.copy(doneEnabled = it)) })
        ReminderCard(stringResource(R.string.strava_setting), stringResource(R.string.strava_setting_sub), s.stravaTitle, { change(s.copy(stravaTitle = it)) })
        ReminderCard(stringResource(R.string.rem_missed), stringResource(R.string.rem_missed_sub), s.missedEnabled, { change(s.copy(missedEnabled = it)) },
            s.missedTime, { pickTime(s.missedTime) { change(s.copy(missedTime = it)) } })
        ReminderCard(stringResource(R.string.rem_race), stringResource(R.string.rem_race_sub), s.raceEnabled, { change(s.copy(raceEnabled = it)) },
            s.raceTime, { pickTime(s.raceTime) { change(s.copy(raceTime = it)) } })
        ReminderCard(stringResource(R.string.rem_shoes), stringResource(R.string.rem_shoes_sub, s.shoesKm), s.shoesEnabled, { change(s.copy(shoesEnabled = it)) },
            s.shoesTime, { pickTime(s.shoesTime) { change(s.copy(shoesTime = it)) } })
        if (s.shoesEnabled) {
            Label(stringResource(R.string.rem_shoes_km))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                // The AI may have set another number; it is shown too.
                for (km in (SHOE_KM + s.shoesKm).toSortedSet()) DayToggle(km.toString(), s.shoesKm == km, { change(s.copy(shoesKm = km)) }, Modifier.weight(1f))
            }
        }
        ReminderCard(stringResource(R.string.rem_garmin), stringResource(R.string.rem_garmin_sub), s.garminEnabled, { change(s.copy(garminEnabled = it)) })
        ReminderCard(stringResource(R.string.rem_weekly), stringResource(R.string.rem_weekly_sub), s.weeklyEnabled, { change(s.copy(weeklyEnabled = it)) },
            s.weeklyTime, { pickTime(s.weeklyTime) { change(s.copy(weeklyTime = it)) } })
        if (s.weeklyEnabled) {
            Label(stringResource(R.string.rem_day))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                for (d in 0..6) DayToggle(DAY_TAG[d], s.weeklyDay == d, { change(s.copy(weeklyDay = d)) }, Modifier.weight(1f))
            }
        }
        Muted(stringResource(R.string.rem_footer))
    }
}

/** One notification: its switch and, while it is on, its [time] when it has one. */
@Composable
private fun ReminderCard(title: String, sub: String, on: Boolean, onToggle: (Boolean) -> Unit, time: String? = null, onTime: () -> Unit = {}) {
    ListCard(listOfNotNull(
        { ListRow(title, sub) { Toggle(on, onToggle) } },
        if (on && time != null) ({ ListRow(stringResource(R.string.rem_time), time, onClick = onTime) }) else null,
    ))
}

@Composable
internal fun Toggle(on: Boolean, onChange: (Boolean) -> Unit) {
    Switch(
        checked = on, onCheckedChange = onChange,
        colors = SwitchDefaults.colors(checkedTrackColor = C.Lime, checkedThumbColor = C.Bg),
    )
}
