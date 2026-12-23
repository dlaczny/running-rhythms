package com.dlaczny.runningrhythms.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.dlaczny.runningrhythms.R

private const val PAGES = 4

/**
 * What a new runner sees on the first start: what the app is, an optional Garmin connection, and
 * the three answers the plan needs. Every page can be skipped; nothing here is required.
 */
@Composable
fun OnboardingScreen(
    garmin: GarminState, model: AppModel, busy: String?, page: Int, onPage: (Int) -> Unit,
    onStart: () -> Unit, onSkip: () -> Unit, onAi: () -> Unit,
) {
    Screen(
        onBack = if (page > 0) ({ onPage(page - 1) }) else null,
        header = {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                repeat(PAGES) { i -> Box(Modifier.weight(1f).height(4.dp).clip(RoundedCornerShape(2.dp)).background(if (i <= page) C.Lime else C.Line)) }
            }
        },
        bottom = {
            if (page < PAGES - 1) {
                PrimaryButton(stringResource(if (page == 1 && !garmin.signedIn) R.string.onb_garmin_later else R.string.wiz_next), { onPage(page + 1) })
                SecondaryButton(stringResource(R.string.onb_skip_all), onSkip, enabled = busy == null)
            } else {
                PrimaryButton(stringResource(R.string.onb_create), onStart)
                SecondaryButton(stringResource(R.string.onb_look_around), onSkip)
            }
        },
    ) {
        when (page) {
            0 -> {
                Box(Modifier.padding(top = 24.dp).size(72.dp).clip(RoundedCornerShape(18.dp)).background(C.Card), contentAlignment = Alignment.Center) {
                    Text("RR", style = Display, fontSize = 30.sp, color = C.Lime, fontStyle = FontStyle.Italic)
                }
                Overline("Running Rhythms", C.Lime)
                H1(stringResource(R.string.home_tagline), 40.sp)
                Body(stringResource(R.string.home_pitch), C.Muted, 16.sp)
                listOf(R.string.home_feat1, R.string.home_feat2, R.string.home_feat3).forEach { Bullet(stringResource(it)) }
            }
            1 -> {
                Overline(stringResource(R.string.onb_optional), C.Lime)
                H1(stringResource(R.string.onb_garmin_title))
                Body(stringResource(R.string.onb_garmin_body), C.Muted, 16.sp)
                listOf(R.string.wiz_fetch1, R.string.wiz_fetch2, R.string.wiz_fetch3, R.string.wiz_fetch4).forEach { Bullet(stringResource(it)) }
                if (garmin.signedIn) RrCard { Body(stringResource(R.string.home_garmin_connected), C.GreenText) }
                else RrCard { GarminSignIn(garmin, model, busy) }
                Muted(stringResource(R.string.onb_garmin_without))
            }
            2 -> {
                Overline(stringResource(R.string.onb_optional), C.Lime)
                H1(stringResource(R.string.onb_ai_page_title))
                Body(stringResource(R.string.onb_ai_page_what), C.Muted, 16.sp)
                Bullet(stringResource(R.string.onb_ai_can1))
                Bullet(stringResource(R.string.onb_ai_can2))
                Bullet(stringResource(R.string.onb_ai_can3))
                RrCard {
                    Body(stringResource(R.string.onb_ai_safe_title), C.Text)
                    Muted(stringResource(R.string.onb_ai_safe_body))
                }
                Body(stringResource(R.string.onb_ai_steps_title), C.Text)
                Bullet(stringResource(R.string.onb_ai_step1))
                Bullet(stringResource(R.string.onb_ai_step2))
                Bullet(stringResource(R.string.onb_ai_step3))
                SecondaryButton(stringResource(R.string.onb_ai_open), onAi)
                Muted(stringResource(R.string.onb_ai_later))
            }
            else -> {
                Overline(stringResource(R.string.onb_last), C.Lime)
                H1(stringResource(R.string.onb_three_title))
                Bullet(stringResource(R.string.onb_q_goal))
                Bullet(stringResource(R.string.onb_q_level))
                Bullet(stringResource(R.string.onb_q_days))
                Muted(stringResource(R.string.onb_changeable))
            }
        }
    }
}

@Composable
private fun Bullet(text: String) {
    Row(verticalAlignment = Alignment.Top, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Box(Modifier.padding(top = 8.dp)) { Dot(C.Lime, 8.dp) }
        Body(text)
    }
}
