package com.dlaczny.runningrhythms.ui

import androidx.compose.ui.res.stringResource
import com.dlaczny.runningrhythms.R

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.dlaczny.runningrhythms.domain.Durations
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import com.dlaczny.runningrhythms.domain.Plan

/** Connections, training settings and the app. */
@Composable
fun SettingsScreen(
    plan: Plan?, garmin: GarminState, lastSync: String?, model: AppModel, busy: String?,
    onBack: () -> Unit, onGarmin: () -> Unit, onHost: () -> Unit, onReminders: () -> Unit, onEditPlan: () -> Unit, onHrZones: () -> Unit, onGuide: () -> Unit, onShoes: () -> Unit = {}, onSupport: () -> Unit = {}, onBestTime: () -> Unit = {}, onBackup: () -> Unit = {}, onChanges: () -> Unit = {},
) {
    val athlete by model.athlete.collectAsState()
    val notif by model.notifications.collectAsState()
    val context = LocalContext.current
    val update by model.update.collectAsState()
    val version = LocalContext.current.let { runCatching { it.packageManager.getPackageInfo(it.packageName, 0).versionName }.getOrNull() } ?: "?"
    Screen(title = stringResource(R.string.settings_title), onBack = onBack) {
        Label(stringResource(R.string.set_connections))
        ListCard(listOf(
            {
                ListRow(
                    "Garmin Connect",
                    if (garmin.needsSignIn) stringResource(R.string.set_garmin_relogin) else if (!garmin.signedIn) stringResource(R.string.set_not_connected) else lastSync?.let { stringResource(R.string.set_connected_sync, fmtSyncTime(it)) } ?: stringResource(R.string.set_connected),
                    onClick = onGarmin,
                ) {
                    if (garmin.signedIn) {
                        Box(Modifier.height(36.dp).clip(RoundedCornerShape(10.dp)).background(C.Card2).clickable(enabled = busy == null) { model.syncRuns() }.padding(horizontal = 12.dp), contentAlignment = Alignment.Center) {
                            Text(if (busy != null) "…" else stringResource(R.string.set_sync), fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = C.Lime)
                        }
                    } else Chevron(color = C.Muted, size = 14.dp)
                }
            },
            { ListRow(stringResource(R.string.host_title), stringResource(R.string.set_host_sub), onClick = onHost) },
            { ListRow(stringResource(R.string.rem_title), if (notif.anyEnabled) stringResource(R.string.rem_sub_on, listOf(notif.workoutEnabled, notif.tomorrowEnabled, notif.doneEnabled, notif.missedEnabled, notif.raceEnabled, notif.weeklyEnabled, notif.garminEnabled, notif.shoesEnabled).count { it }) else stringResource(R.string.rem_sub_off), onClick = onReminders) },
            { ListRow(stringResource(R.string.set_backup), stringResource(R.string.set_backup_sub), onClick = onBackup) },
            { ListRow(stringResource(R.string.chg_title), stringResource(R.string.chg_sub), onClick = onChanges) },
        ))
        Label(stringResource(R.string.set_training))
        ListCard(listOfNotNull(
            plan?.let { p -> { ListRow(stringResource(R.string.set_current_result), stringResource(R.string.set_current_sub, fmtKm(p.profile.recentRace.distanceKm), Durations.formatDuration(p.profile.recentRace.timeSec)), onClick = onEditPlan) } },
            plan?.let { p -> { ListRow(stringResource(R.string.set_run_days), p.profile.runDays.joinToString(" ") { DAY_TAG[it] } + (p.profile.altRunDays?.let { a -> " / " + a.joinToString(" ") { DAY_TAG[it] } } ?: "") + " · " + stringResource(R.string.set_long_day, DAY_TAG[p.profile.longRunDay]), onClick = onEditPlan) } },
            if (garmin.signedIn) ({ ListRow(stringResource(R.string.set_push_week), stringResource(R.string.set_push_week_sub), onClick = { model.pushUpcoming(7) }) }) else null,
            plan?.let { p -> {
                val s = p.profile.support?.takeIf { it.enabled }
                ListRow(stringResource(R.string.support_title), s?.let { stringResource(R.string.support_on_sub, it.strengthPerWeek, it.mobilityPerWeek, it.minutes) } ?: stringResource(R.string.support_off_sub), onClick = onSupport)
            } },
            { ListRow(stringResource(R.string.bt_title), bestTimeSub(notif.bestTime), onClick = onBestTime) },
            { ListRow(stringResource(R.string.shoes_title), stringResource(R.string.shoes_sub), onClick = onShoes) },
            { ListRow(stringResource(R.string.hr_title), athlete?.heartRate?.maxHr?.let { stringResource(R.string.set_hr_from_garmin, it) } ?: stringResource(R.string.set_hr_fetch), onClick = onHrZones) },
        ))
        Label(stringResource(R.string.set_app))
        ListCard(listOf(
            { ListRow(stringResource(R.string.guide_title), stringResource(R.string.set_guide_sub), onClick = onGuide) },
            { ListRow(stringResource(R.string.set_units), "km, min/km") { } },
            { ListRow(stringResource(R.string.set_version), "Running Rhythms $version") { } },
            {
                val found = (update as? com.dlaczny.runningrhythms.domain.UpdateResult.Available)?.release
                ListRow(
                    stringResource(R.string.upd_row),
                    if (found != null) stringResource(R.string.upd_row_available, found.version) else stringResource(R.string.upd_row_sub),
                    onClick = {
                        if (found != null) {
                            // The browser downloads the APK and Android asks for one confirmation to install it.
                            val link = found.apkUrl ?: found.pageUrl
                            runCatching { context.startActivity(android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse(link)).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)) }
                        } else model.checkForUpdate(version, manual = true)
                    },
                )
            },
        ))
        Muted(stringResource(R.string.set_footer))
    }
}
