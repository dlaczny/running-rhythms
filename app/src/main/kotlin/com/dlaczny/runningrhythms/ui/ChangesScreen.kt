package com.dlaczny.runningrhythms.ui

import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import com.dlaczny.runningrhythms.R
import com.dlaczny.runningrhythms.data.LoggedChange

/** The change log: what changed the plan, when and by whom, with a way back to before each change. */
@Composable
fun ChangesScreen(model: AppModel, busy: String?, onBack: () -> Unit) {
    val changes by remember { model.changeLog() }.collectAsState(null)
    var asking by remember { mutableStateOf<LoggedChange?>(null) }
    Screen(title = stringResource(R.string.chg_title), onBack = onBack) {
        Muted(stringResource(R.string.chg_intro))
        val list = changes ?: return@Screen
        if (list.isEmpty()) Muted(stringResource(R.string.chg_empty))
        else ListCard(list.map { c ->
            {
                val who = stringResource(when (c.author) { "ai" -> R.string.chg_ai; "insights" -> R.string.chg_insights; else -> R.string.chg_you })
                ListRow(c.summary, "${fmtSyncTime(c.at)} · $who" + if (c.undone) " · " + stringResource(R.string.chg_undone) else "") {
                    if (!c.undone) TextButton({ asking = c }, enabled = busy == null) { Text(stringResource(R.string.common_undo), color = C.Orange) }
                }
            }
        })
    }
    asking?.let { c ->
        val later = changes.orEmpty().count { it.id > c.id && !it.undone }
        AlertDialog(
            onDismissRequest = { asking = null },
            containerColor = C.Card2,
            title = { Text(stringResource(R.string.chg_ask_title), color = C.Text) },
            text = { Text(c.summary + if (later > 0) "\n\n" + pluralStringResource(R.plurals.chg_ask_later, later, later) else "", color = C.Text) },
            confirmButton = { TextButton(onClick = { asking = null; model.undoChange(c.id) }) { Text(stringResource(R.string.common_undo), color = C.Orange) } },
            dismissButton = { TextButton(onClick = { asking = null }) { Text(stringResource(R.string.common_cancel), color = C.Muted) } },
        )
    }
}
