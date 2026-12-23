package com.dlaczny.runningrhythms.hostmode

import androidx.compose.ui.res.stringResource
import com.dlaczny.runningrhythms.R
import com.dlaczny.runningrhythms.Txt

import android.content.ClipData
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.dlaczny.runningrhythms.host.AiAccess
import com.dlaczny.runningrhythms.host.AiPolicy
import com.dlaczny.runningrhythms.host.ChangeInfo
import kotlinx.coroutines.launch

private val Green = Color(0xFF4CC38A)
private val Amber = Color(0xFFF2A541)
private val Grey = Color(0xFF8A939D)

/**
 * "Host server for AI": turns the server on and off, shows the address and token to give Claude
 * Code, what the AI may change, and what it changed in this session (with undo).
 * The server runs only while this screen is open, and the screen stays on.
 */
@Composable
fun HostServerScreen(host: HostController, onBack: () -> Unit) {
    val status by host.status.collectAsState()
    val proposals by host.proposals.proposals.collectAsState()
    val sessionStart by host.sessionStartedAt.collectAsState()
    val scope = rememberCoroutineScope()
    val clipboard = LocalClipboard.current
    val view = LocalView.current
    var token by remember { mutableStateOf(host.token()) }
    var showToken by remember { mutableStateOf(false) }
    var changes by remember { mutableStateOf<List<ChangeInfo>>(emptyList()) }
    var message by remember { mutableStateOf<String?>(null) }

    // The screen must not go dark while the server runs, and leaving the screen stops the server.
    DisposableEffect(status.running) {
        view.keepScreenOn = status.running
        onDispose { view.keepScreenOn = false }
    }
    DisposableEffect(Unit) { onDispose { host.stop() } }

    // Refresh the list of AI changes while it runs, and once more after each request.
    LaunchedEffect(sessionStart, status.requests, status.running, status.busy) {
        if (!status.busy) changes = host.changesThisSession()
    }

    // Android 17 blocks the home network for apps without the local network permission: ask first.
    val context = androidx.compose.ui.platform.LocalContext.current
    val askLocalNetwork = androidx.activity.compose.rememberLauncherForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.RequestPermission(),
    ) { granted ->
        if (granted) scope.launch { host.start() }
        else message = Txt.s(R.string.host_local_net_denied)
    }
    fun startServer() {
        val needs = android.os.Build.VERSION.SDK_INT >= 37 &&
            context.checkSelfPermission(LOCAL_NETWORK) != android.content.pm.PackageManager.PERMISSION_GRANTED
        if (needs) askLocalNetwork.launch(LOCAL_NETWORK) else scope.launch { host.start() }
    }

    fun copy(label: String, text: String) = scope.launch {
        clipboard.setClipEntry(androidx.compose.ui.platform.ClipEntry(ClipData.newPlainText(label, text)))
        message = Txt.s(R.string.host_copied, label)
    }

    Surface(Modifier.fillMaxSize()) {
        Column(
            Modifier.safeDrawingPadding().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TextButton(onClick = onBack) { Text("‹ " + stringResource(R.string.common_back)) }
                Text(stringResource(R.string.host_title), style = MaterialTheme.typography.titleLarge)
            }

            // The big indicator: a spinner while the server is on.
            Column(Modifier.fillMaxWidth().padding(vertical = 8.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Box(Modifier.size(132.dp), contentAlignment = Alignment.Center) {
                    if (status.running) CircularProgressIndicator(Modifier.size(132.dp), color = Green, strokeWidth = 5.dp)
                    Text(
                        if (status.running) stringResource(R.string.host_running) else stringResource(R.string.host_off),
                        fontWeight = FontWeight.Bold, fontSize = 18.sp, color = if (status.running) Green else Grey,
                    )
                }
                Text(
                    when {
                        !status.running -> stringResource(R.string.host_hint_off)
                        status.busy -> stringResource(R.string.host_hint_busy)
                        status.requests == 0 -> stringResource(R.string.host_hint_wait)
                        else -> stringResource(R.string.host_hint_next, status.requests)
                    },
                    color = Grey, textAlign = TextAlign.Center,
                )
            }

            if (status.running) {
                Notice(stringResource(R.string.host_keep_open))
            } else {
                Card {
                    Text(stringResource(R.string.host_howto_title), fontWeight = FontWeight.SemiBold)
                    Text(stringResource(R.string.host_howto_what), color = Grey)
                    Text(stringResource(R.string.host_howto_1))
                    Text(stringResource(R.string.host_howto_2))
                    Text(stringResource(R.string.host_howto_3))
                    Text(stringResource(R.string.host_howto_try), color = Grey)
                }
            }
            status.error?.let { Notice(it, danger = true) }

            if (status.running && status.address != null) {
                val address = status.address!!
                Card {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                        Text(stringResource(R.string.host_address), color = Grey)
                        Text(address, fontFamily = FontFamily.Monospace)
                    }
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                        Text(stringResource(R.string.host_token), color = Grey)
                        Text(if (showToken) token else token.take(3) + "••••" + token.takeLast(4), fontFamily = FontFamily.Monospace)
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        TextButton(onClick = { showToken = !showToken }) { Text(if (showToken) stringResource(R.string.host_hide_token) else stringResource(R.string.host_show_token)) }
                        TextButton(onClick = { copy(Txt.s(R.string.host_token_word), token) }) { Text(stringResource(R.string.host_copy_token)) }
                        TextButton(onClick = { token = host.newToken(); message = Txt.s(R.string.host_new_token_msg) }) { Text(stringResource(R.string.host_new)) }
                    }
                }
                Card {
                    Text(stringResource(R.string.host_command_title), fontWeight = FontWeight.SemiBold)
                    val command = "claude mcp add --transport http running-rhythms http://$address/mcp --header \"Authorization: Bearer $token\""
                    Text(command.replace(token, token.take(3) + "••••" + token.takeLast(4)), fontFamily = FontFamily.Monospace, fontSize = 12.sp)
                    TextButton(onClick = { copy(Txt.s(R.string.host_command_word), command) }) { Text(stringResource(R.string.host_copy_command)) }
                }
            }

            Text(stringResource(R.string.host_what_ai_changes), style = MaterialTheme.typography.labelLarge, color = Grey)
            Card {
                for (area in AiPolicy.areas) {
                    val (color, label) = when (area.access) {
                        AiAccess.EDIT -> Green to stringResource(R.string.host_access_edit)
                        AiAccess.PROPOSE -> Amber to stringResource(R.string.host_access_propose)
                        AiAccess.READ_ONLY -> Grey to stringResource(R.string.host_access_read)
                    }
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        Box(Modifier.size(8.dp).padding(0.dp)) { Surface(Modifier.fillMaxSize(), shape = RoundedCornerShape(50), color = color) {} }
                        Text(area.label, Modifier.weight(1f))
                        Text(label, color = color)
                    }
                }
            }

            if (proposals.isNotEmpty()) {
                Text(stringResource(R.string.host_proposals), style = MaterialTheme.typography.labelLarge, color = Amber)
                for (p in proposals) Card {
                    Text(p.title, fontWeight = FontWeight.SemiBold)
                    Text(p.details, color = Grey)
                    TextButton(onClick = { host.proposals.dismiss(p.id) }) { Text(stringResource(R.string.host_dismiss)) }
                }
            }

            if (sessionStart != null) {
                Text(if (status.running) stringResource(R.string.host_changes_now) else stringResource(R.string.host_changes_last), style = MaterialTheme.typography.labelLarge, color = Grey)
                if (changes.isEmpty()) {
                    Text(stringResource(R.string.host_no_changes), color = Grey)
                } else {
                    for (c in changes) Card {
                        Text(c.summary + if (c.undone) "  " + stringResource(R.string.host_undone_suffix) else "")
                        if (!c.undone) {
                            TextButton(onClick = {
                                scope.launch {
                                    message = try {
                                        host.undo(c.id)
                                        changes = host.changesThisSession()
                                        Txt.s(R.string.host_undo_done)
                                    } catch (e: Exception) {
                                        Txt.s(R.string.host_undo_failed, e.message ?: "")
                                    }
                                }
                            }) { Text(stringResource(R.string.host_undo_btn)) }
                        }
                    }
                }
            }

            message?.let { Text(it, color = Grey) }

            if (status.running) {
                OutlinedButton(onClick = { host.stop() }, Modifier.fillMaxWidth().padding(top = 8.dp), colors = ButtonDefaults.outlinedButtonColors(contentColor = Color(0xFFF2777A))) {
                    Text(stringResource(R.string.host_stop), Modifier.padding(vertical = 8.dp))
                }
            } else {
                Button(onClick = { startServer() }, Modifier.fillMaxWidth().padding(top = 8.dp)) {
                    Text(stringResource(R.string.host_start), Modifier.padding(vertical = 8.dp))
                }
            }
        }
    }
}

@Composable
private fun Card(content: @Composable androidx.compose.foundation.layout.ColumnScope.() -> Unit) {
    Surface(shape = RoundedCornerShape(16.dp), tonalElevation = 2.dp, modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp), content = content)
    }
}

@Composable
private fun Notice(text: String, danger: Boolean = false) {
    val color = if (danger) Color(0xFFF2777A) else Amber
    Surface(shape = RoundedCornerShape(14.dp), color = color.copy(alpha = 0.16f), modifier = Modifier.fillMaxWidth()) {
        Text(text, Modifier.padding(12.dp), color = color, fontSize = 13.sp)
    }
}
private const val LOCAL_NETWORK = "android.permission.ACCESS_LOCAL_NETWORK"
