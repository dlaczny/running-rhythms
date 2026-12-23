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

/** Reminders: today's workout and the weekly plan check, each with its own time. */
@Composable
fun RemindersScreen(model: AppModel, onBack: () -> Unit) {
    val s by model.notifications.collectAsState()
    val context = LocalContext.current
    var recheck by remember { mutableIntStateOf(0) }
    val allowed = remember(recheck) { Reminders.allowed(context) }
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { recheck++ }

    fun change(n: NotificationSettings) {
        model.setNotifications(n)
        if ((n.workoutEnabled || n.weeklyEnabled) && Build.VERSION.SDK_INT >= 33 && !Reminders.allowed(context)) ask.launch(Manifest.permission.POST_NOTIFICATIONS)
    }
    fun pickTime(current: String, done: (String) -> Unit) {
        val t = Notifications.parseTime(current)
        TimePickerDialog(context, { _, h, m -> done("%02d:%02d".format(h, m)) }, t?.hour ?: 7, t?.minute ?: 0, true).show()
    }

    Screen(title = stringResource(R.string.rem_title), onBack = onBack) {
        if ((s.workoutEnabled || s.weeklyEnabled) && !allowed) {
            RrCard {
                Muted(stringResource(R.string.rem_blocked))
                SecondaryButton(stringResource(R.string.rem_open_system), onClick = {
                    context.startActivity(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName))
                }, height = 44.dp)
            }
        }
        ListCard(listOfNotNull(
            { ListRow(stringResource(R.string.rem_workout), stringResource(R.string.rem_workout_sub)) { Toggle(s.workoutEnabled) { change(s.copy(workoutEnabled = it)) } } },
            if (s.workoutEnabled) ({ ListRow(stringResource(R.string.rem_time), s.workoutTime, onClick = { pickTime(s.workoutTime) { change(s.copy(workoutTime = it)) } }) }) else null,
        ))
        ListCard(listOfNotNull(
            { ListRow(stringResource(R.string.rem_weekly), stringResource(R.string.rem_weekly_sub)) { Toggle(s.weeklyEnabled) { change(s.copy(weeklyEnabled = it)) } } },
            if (s.weeklyEnabled) ({ ListRow(stringResource(R.string.rem_time), s.weeklyTime, onClick = { pickTime(s.weeklyTime) { change(s.copy(weeklyTime = it)) } }) }) else null,
        ))
        if (s.weeklyEnabled) {
            Label(stringResource(R.string.rem_day))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                for (d in 0..6) DayToggle(DAY_TAG[d], s.weeklyDay == d, { change(s.copy(weeklyDay = d)) }, Modifier.weight(1f))
            }
        }
        Muted(stringResource(R.string.rem_footer))
    }
}

@Composable
private fun Toggle(on: Boolean, onChange: (Boolean) -> Unit) {
    Switch(
        checked = on, onCheckedChange = onChange,
        colors = SwitchDefaults.colors(checkedTrackColor = C.Lime, checkedThumbColor = C.Bg),
    )
}
