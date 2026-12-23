package com.dlaczny.runningrhythms.ui

import com.dlaczny.runningrhythms.currentLang

import androidx.compose.ui.res.stringResource
import com.dlaczny.runningrhythms.R

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.dlaczny.runningrhythms.domain.Guide
import com.dlaczny.runningrhythms.domain.GuideSection

/** "How the app works": how the plan, volume, paces and the rest are worked out, section by section. */
@Composable
fun GuideScreen(onBack: () -> Unit) {
    BackHandler(onBack = onBack)
    val sections = remember { Guide.sections(currentLang()) }
    var openId by remember { mutableStateOf<String?>(sections.first().id) }
    Screen(title = stringResource(R.string.guide_title), onBack = onBack) {
        Muted(stringResource(R.string.guide_intro))
        sections.forEach { s ->
            GuideCard(s, open = openId == s.id) { openId = if (openId == s.id) null else s.id }
        }
    }
}

@Composable
private fun GuideCard(s: GuideSection, open: Boolean, onToggle: () -> Unit) {
    RrCard {
        Row(
            Modifier.fillMaxWidth().clickable(onClick = onToggle),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(s.title, fontSize = 17.sp, fontWeight = FontWeight.SemiBold, color = C.Text)
                Text(s.summary, fontSize = 13.sp, color = C.Muted)
            }
            Text(if (open) "−" else "+", fontSize = 22.sp, color = C.Lime)
        }
        if (open) {
            Column(Modifier.padding(top = 12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                s.body.forEach { p ->
                    if (p.startsWith("• ")) {
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text("•", fontSize = 15.sp, color = C.Lime)
                            Body(p.removePrefix("• "), size = 14.sp)
                        }
                    } else {
                        Body(p, size = 14.sp)
                    }
                }
            }
        }
    }
}
