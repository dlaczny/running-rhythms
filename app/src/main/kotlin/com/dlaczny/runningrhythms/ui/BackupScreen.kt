package com.dlaczny.runningrhythms.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import com.dlaczny.runningrhythms.R
import com.dlaczny.runningrhythms.domain.Dates

/** Saving everything to a file of the runner's choice, and restoring from one. */
@Composable
fun BackupScreen(model: AppModel, busy: String?, onBack: () -> Unit) {
    val context = LocalContext.current
    val waiting by model.backup.collectAsState()
    val save = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        // "wt" also cuts off the rest of a longer file that is being replaced.
        if (uri != null) model.exportBackup { context.contentResolver.openOutputStream(uri, "wt") }
    }
    val open = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) model.readBackup { context.contentResolver.openInputStream(uri) }
    }
    Screen(title = stringResource(R.string.set_backup), onBack = onBack) {
        RrCard {
            Label(stringResource(R.string.bak_auto_title), C.Text)
            Muted(stringResource(R.string.bak_auto_body))
        }
        RrCard {
            Label(stringResource(R.string.bak_file_title), C.Text)
            Muted(stringResource(R.string.bak_file_body))
        }
        PrimaryButton(busy ?: stringResource(R.string.bak_save), { save.launch("running-rhythms-${Dates.today()}.json") }, enabled = busy == null)
        // Some file apps do not know the JSON type, so any file can be picked; the content is checked.
        SecondaryButton(stringResource(R.string.bak_restore), { open.launch(arrayOf("*/*")) }, enabled = busy == null)
        Muted(stringResource(R.string.bak_not_included))
    }
    waiting?.let { b ->
        AlertDialog(
            onDismissRequest = model::dismissBackup,
            containerColor = C.Card2,
            title = { Text(stringResource(R.string.bak_confirm_title), color = C.Text) },
            text = {
                Text(
                    stringResource(R.string.bak_confirm_body, fmtDate(b.createdAt.take(10)), b.plan?.workouts?.size ?: 0, b.activities.size, b.races?.size ?: 0),
                    color = C.Text,
                )
            },
            confirmButton = { TextButton(onClick = model::restoreBackup) { Text(stringResource(R.string.bak_confirm_yes), color = C.Lime) } },
            dismissButton = { TextButton(onClick = model::dismissBackup) { Text(stringResource(R.string.common_cancel), color = C.Muted) } },
        )
    }
}
