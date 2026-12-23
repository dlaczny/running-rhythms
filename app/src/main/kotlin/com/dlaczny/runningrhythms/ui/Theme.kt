package com.dlaczny.runningrhythms.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import com.dlaczny.runningrhythms.domain.WorkoutType

/** Running Rhythms colours, from the mockups: dark ground, lime accent, one colour per kind of effort. */
object C {
    val Bg = Color(0xFF0E1012)
    val Card = Color(0xFF171A1D)
    val Card2 = Color(0xFF20242A)
    val Line = Color(0xFF2A2F36)
    val Text = Color(0xFFF2F4F5)
    val Muted = Color(0xFFA3ABB4)
    val Dim = Color(0xFF5B6470)
    val Lime = Color(0xFFC8F25A)
    val Green = Color(0xFF4CC38A)
    val Orange = Color(0xFFF2A541)
    val Red = Color(0xFFF2777A)
    /** Strength & mobility, next to the runs. */
    val Blue = Color(0xFF5AA9F2)
    val Purple = Color(0xFF9B7BF0)
    val GreenText = Color(0xFF7FE0AE)
}

@Composable
fun RrTheme(content: @Composable () -> Unit) {
    val base = Typography()
    MaterialTheme(
        colorScheme = darkColorScheme(
            primary = C.Lime, onPrimary = C.Bg,
            secondary = C.Green, onSecondary = C.Bg,
            background = C.Bg, onBackground = C.Text,
            surface = C.Bg, onSurface = C.Text,
            surfaceVariant = C.Card2, onSurfaceVariant = C.Muted,
            surfaceContainer = C.Card, surfaceContainerHigh = C.Card2, surfaceContainerHighest = C.Card2,
            surfaceContainerLow = C.Card, surfaceContainerLowest = C.Bg,
            outline = C.Line, outlineVariant = C.Line,
            error = C.Red, onError = C.Bg,
            secondaryContainer = C.Card2, onSecondaryContainer = C.Text,
        ),
        typography = base.copy(
            headlineMedium = base.headlineMedium.copy(fontWeight = FontWeight.Bold),
            headlineSmall = base.headlineSmall.copy(fontWeight = FontWeight.Bold),
        ),
        content = content,
    )
}

/** Headings: bold, slightly tight, like Space Grotesk in the mockups. */
val Display = TextStyle(fontFamily = FontFamily.SansSerif, fontWeight = FontWeight.Bold, letterSpacing = (-0.3).sp)

/** One colour per kind of workout: the workout's bar, calendar dot and tinted card. */
fun typeColor(t: WorkoutType): Color = when (t) {
    WorkoutType.EASY -> C.Green
    WorkoutType.LONG -> C.Purple
    WorkoutType.TEMPO, WorkoutType.PROGRESSION, WorkoutType.FARTLEK -> C.Orange
    WorkoutType.INTERVALS, WorkoutType.HILLS, WorkoutType.TIME_TRIAL -> C.Red
    WorkoutType.RACE -> C.Lime
    WorkoutType.CUSTOM -> C.Muted
}

/** Dark card tinted with the workout's colour, for the big card on the start screen. */
fun typeTint(t: WorkoutType): Color = lerp(C.Bg, typeColor(t), 0.2f)

/** The workout colour lightened for text on its tinted card. */
fun typeLight(t: WorkoutType): Color = lerp(typeColor(t), Color.White, 0.3f)
