package com.dlaczny.runningrhythms.ui

import androidx.compose.ui.res.stringResource
import com.dlaczny.runningrhythms.R
import com.dlaczny.runningrhythms.Txt

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.dlaczny.runningrhythms.domain.Activity
import com.dlaczny.runningrhythms.domain.Durations

@Composable
private fun Field(label: String, value: String, onChange: (String) -> Unit, type: KeyboardType, secret: Boolean = false) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Label(label)
        BasicTextField(
            value, onChange, singleLine = true,
            textStyle = TextStyle(color = C.Text, fontSize = 16.sp),
            cursorBrush = SolidColor(C.Lime),
            visualTransformation = if (secret) PasswordVisualTransformation() else VisualTransformation.None,
            keyboardOptions = KeyboardOptions(keyboardType = type),
            modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(C.Bg).border(1.dp, C.Line, RoundedCornerShape(12.dp)).padding(14.dp),
        )
    }
}

/**
 * Sign-in to Garmin Connect: e-mail and password, then the code Garmin sends when it asks for
 * one. The password goes to Garmin only and is not saved.
 */
@Composable
fun GarminSignIn(state: GarminState, model: AppModel, busy: String?) {
    var email by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var code by remember { mutableStateOf("") }
    Column(verticalArrangement = Gap) {
        if (!state.mfaPending) {
            Field("E-mail", email, { email = it }, KeyboardType.Email)
            Field(stringResource(R.string.gar_password), password, { password = it }, KeyboardType.Password, secret = true)
            PrimaryButton(busy ?: stringResource(R.string.gar_connect), { model.signIn(email, password.toCharArray()); password = "" },
                enabled = busy == null && email.isNotBlank() && password.isNotBlank())
            Muted(stringResource(R.string.gar_password_note))
        } else {
            Muted(stringResource(R.string.gar_code_sent))
            Field(stringResource(R.string.gar_code), code, { code = it.filter(Char::isDigit).take(8) }, KeyboardType.NumberPassword)
            PrimaryButton(busy ?: stringResource(R.string.gar_confirm), { model.submitMfa(code) }, enabled = busy == null && code.length >= 4)
        }
    }
}

/** Garmin Connect: the connection, syncing runs, sending the week and the last runs. */
@Composable
fun GarminScreen(state: GarminState, activities: List<Activity>, lastSync: String?, model: AppModel, busy: String?, onBack: () -> Unit) {
    Screen(title = "Garmin Connect", onBack = onBack) {
        if (!state.signedIn) {
            if (state.needsSignIn) RrCard {
                Text(stringResource(R.string.gar_relogin_title), fontSize = 16.sp, color = C.Orange)
                Muted(stringResource(R.string.gar_relogin_body))
            }
            RrCard { GarminSignIn(state, model, busy) }
        } else {
            RrCard {
                Text(stringResource(R.string.gar_connected), fontSize = 16.sp, color = C.GreenText)
                Muted(lastSync?.let { stringResource(R.string.gar_last_sync, fmtSyncTime(it)) } ?: stringResource(R.string.gar_no_sync))
            }
            PrimaryButton(busy ?: stringResource(R.string.gar_sync_runs), { model.syncRuns() }, enabled = busy == null)
            val watch by model.watch.collectAsState()
            LaunchedEffect(Unit) { model.reloadWatch() }
            ListCard(listOf({ ListRow(stringResource(R.string.gar_auto_send), stringResource(R.string.gar_auto_send_sub, watch.days)) { Toggle(watch.autoSend, model::setAutoSend) } }))
            SecondaryButton(stringResource(R.string.common_push_7), { model.pushUpcoming(7) }, enabled = busy == null)
            SecondaryButton(stringResource(R.string.gar_disconnect), { model.signOut() }, enabled = busy == null)
        }
        if (activities.isNotEmpty()) {
            Label(stringResource(R.string.common_recent_runs))
            ListCard(activities.take(10).map { a -> { ListRow(a.name, "${fmtDate(a.date)} · ${fmtKm(Math.round(a.distanceM / 100) / 10.0)} · ${Durations.formatDuration(a.durationSec)}") } })
        }
    }
}

/** "today 20:04", "yesterday 7:10" or "18.12 20:04" from an ISO instant. */
fun fmtSyncTime(iso: String): String = runCatching {
    val t = java.time.Instant.parse(iso).atZone(java.time.ZoneId.systemDefault())
    val today = java.time.LocalDate.now()
    val hm = "%d:%02d".format(t.hour, t.minute)
    when (t.toLocalDate()) {
        today -> Txt.s(R.string.sync_today, hm)
        today.minusDays(1) -> Txt.s(R.string.sync_yesterday, hm)
        else -> "${fmtDot(t.toLocalDate().toString())} $hm"
    }
}.getOrDefault(iso)
