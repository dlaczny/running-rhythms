package com.dlaczny.runningrhythms.ui

import androidx.compose.ui.res.stringResource
import com.dlaczny.runningrhythms.R

import androidx.compose.foundation.background
import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.dlaczny.runningrhythms.domain.Athlete

private data class Zone(val id: String, @StringRes val name: Int, @StringRes val use: Int, val color: Color)

private val ZONES = listOf(
    Zone("Z1", R.string.zone1_name, R.string.zone1_use, C.Green),
    Zone("Z2", R.string.zone2_name, R.string.zone2_use, C.Lime),
    Zone("Z3", R.string.zone3_name, R.string.zone3_use, C.Orange),
    Zone("Z4", R.string.zone4_name, R.string.zone4_use, C.Red),
    Zone("Z5", R.string.zone5_name, R.string.zone5_use, C.Purple),
)

/** Heart rate zones as Garmin has them, with max and resting heart rate. */
@Composable
fun HrZonesScreen(athlete: Athlete?, signedIn: Boolean, model: AppModel, busy: String?, onBack: () -> Unit) {
    val hr = athlete?.heartRate
    Screen(title = stringResource(R.string.hr_title), onBack = onBack, bottom = {
        if (signedIn) PrimaryButton(busy ?: stringResource(R.string.hr_fetch), { model.refreshAthlete() }, enabled = busy == null)
        else Muted(stringResource(R.string.hr_connect))
    }) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            StatTile(stringResource(R.string.hr_max), hr?.maxHr?.toString() ?: "–", Modifier.weight(1f))
            StatTile(stringResource(R.string.hr_resting), hr?.restingHr?.toString() ?: "–", Modifier.weight(1f))
            StatTile(stringResource(R.string.hr_threshold), hr?.thresholdHr?.toString() ?: "–", Modifier.weight(1f))
        }
        val floors = hr?.zoneFloors.orEmpty()
        ListCard(ZONES.mapIndexed { i, z ->
            {
                val range = when {
                    floors.size != 5 -> "–"
                    i == 0 -> "< ${floors[1]}"
                    i == 4 -> "≥ ${floors[4]}"
                    else -> "${floors[i]}–${floors[i + 1] - 1}"
                }
                Row(Modifier.padding(horizontal = 16.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Box(Modifier.width(6.dp).height(40.dp).clip(RoundedCornerShape(3.dp)).background(z.color))
                    Text(z.id, style = Display, fontSize = 16.sp, color = z.color, modifier = Modifier.width(30.dp))
                    Column(Modifier.weight(1f)) {
                        Text(stringResource(z.name), fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = C.Text)
                        Text(stringResource(z.use), fontSize = 13.sp, color = C.Muted)
                    }
                    Text(range, style = Display, fontSize = 16.sp, color = C.Text)
                }
            }
        })
        Muted(
            when {
                hr == null -> stringResource(R.string.hr_not_fetched)
                floors.size != 5 -> stringResource(R.string.hr_no_ranges)
                else -> stringResource(R.string.hr_ranges_from, athlete.fetchedAt.let(::fmtSyncTime))
            }
        )
    }
}
