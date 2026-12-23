package com.dlaczny.runningrhythms.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.dlaczny.runningrhythms.R
import com.dlaczny.runningrhythms.domain.Workout

/** The runner's own note on a workout: shown when there is one, edited in place. The AI can set it too (set_workout_note). */
@Composable
fun NoteCard(w: Workout, model: AppModel, busy: String?) {
    var editing by remember(w.id) { mutableStateOf(false) }
    var text by remember(w.id, w.note) { mutableStateOf(w.note.orEmpty()) }
    Label(stringResource(R.string.wk_note))
    if (!editing) {
        RrCard {
            if (w.note.isNullOrBlank()) Muted(stringResource(R.string.wk_note_hint)) else Body(w.note.orEmpty())
            TextButton({ editing = true }, enabled = busy == null) {
                Text(stringResource(R.string.wk_note_edit), color = C.Lime)
            }
        }
    } else {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            BasicTextField(
                text, { text = it.take(1000) },
                textStyle = TextStyle(color = C.Text, fontSize = 15.sp),
                cursorBrush = SolidColor(C.Lime),
                modifier = Modifier.fillMaxWidth().heightIn(min = 96.dp).clip(RoundedCornerShape(12.dp)).background(C.Bg)
                    .border(1.dp, C.Line, RoundedCornerShape(12.dp)).padding(14.dp),
            )
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                TextButton({ model.setNote(w, text); editing = false }, enabled = busy == null) {
                    Text(stringResource(R.string.wk_note_save), color = C.Lime)
                }
            }
        }
    }
}
