package com.dlaczny.runningrhythms.ui

import androidx.compose.ui.res.stringResource
import com.dlaczny.runningrhythms.R

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.snapping.rememberSnapFlingBehavior
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.dlaczny.runningrhythms.domain.Durations
import com.dlaczny.runningrhythms.domain.Workout
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filter

val Gap = Arrangement.spacedBy(12.dp)
private val R14 = RoundedCornerShape(14.dp)
private val R18 = RoundedCornerShape(18.dp)

/**
 * A full screen: optional back button and actions on top, a scrolling body and an optional
 * fixed area at the bottom for the main buttons.
 */
@Composable
fun Screen(
    title: String? = null,
    onBack: (() -> Unit)? = null,
    actions: @Composable RowScope.() -> Unit = {},
    header: (@Composable ColumnScope.() -> Unit)? = null,
    bottom: (@Composable ColumnScope.() -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    Column(Modifier.fillMaxSize().background(C.Bg).imePadding()) {
        Row(Modifier.fillMaxWidth().padding(start = 20.dp, end = 20.dp, top = 12.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            onBack?.let { IconButton(stringResource(R.string.common_back), it) { Chevron(left = true) } }
            Box(Modifier.weight(1f)) { header?.let { Column { it() } } }
            actions()
        }
        Column(
            Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = 20.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            title?.let { H1(it) }
            content()
            Spacer(Modifier.height(8.dp))
        }
        bottom?.let { Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 12.dp), verticalArrangement = Gap) { it() } }
    }
}

@Composable
fun H1(text: String, size: TextUnit = 30.sp) = Text(text, style = Display, fontSize = size, color = C.Text, lineHeight = size * 1.1)

@Composable
fun Overline(text: String, color: Color = C.Muted) =
    Text(text.uppercase(), fontSize = 12.sp, fontWeight = FontWeight.SemiBold, letterSpacing = 1.sp, color = color)

@Composable
fun Label(text: String, color: Color = C.Muted) = Text(text, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = color)

@Composable
fun Body(text: String, color: Color = C.Text, size: TextUnit = 15.sp) = Text(text, fontSize = size, color = color, lineHeight = size * 1.4)

@Composable
fun Muted(text: String) = Text(text, fontSize = 14.sp, color = C.Muted, lineHeight = 20.sp)

@Composable
fun SectionTitle(text: String) = Label(text)

@Composable
fun RrCard(
    modifier: Modifier = Modifier,
    color: Color = C.Card,
    onClick: (() -> Unit)? = null,
    padding: Dp = 16.dp,
    content: @Composable ColumnScope.() -> Unit,
) {
    Column(
        modifier.fillMaxWidth().clip(R18).background(color)
            .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier)
            .padding(padding),
        verticalArrangement = Arrangement.spacedBy(8.dp),
        content = content,
    )
}

@Composable
fun PrimaryButton(text: String, onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true, height: Dp = 56.dp) {
    Box(
        modifier.fillMaxWidth().height(height).clip(RoundedCornerShape(16.dp))
            .background(if (enabled) C.Lime else C.Card2)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) { Text(text, color = if (enabled) C.Bg else C.Dim, fontWeight = FontWeight.SemiBold, fontSize = 17.sp) }
}

@Composable
fun SecondaryButton(text: String, onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true, height: Dp = 56.dp) {
    Box(
        modifier.fillMaxWidth().height(height).clip(RoundedCornerShape(16.dp)).background(C.Card)
            .border(1.dp, C.Line, RoundedCornerShape(16.dp))
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) { Text(text, color = if (enabled) C.Text else C.Dim, fontWeight = FontWeight.SemiBold, fontSize = 16.sp) }
}

/** A tile that shows it is picked with a lime border. */
@Composable
fun ChoiceTile(selected: Boolean, onClick: () -> Unit, modifier: Modifier = Modifier, height: Dp = 48.dp, content: @Composable ColumnScope.() -> Unit) {
    Column(
        modifier.heightIn(min = height).clip(R14).background(C.Card)
            .border(BorderStroke(if (selected) 2.dp else 1.dp, if (selected) C.Lime else C.Line), R14)
            .clickable(role = Role.RadioButton, onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.Center,
        content = content,
    )
}

/** A small text choice, such as one of several options in a row. */
@Composable
fun Choice(text: String, selected: Boolean, onClick: () -> Unit, modifier: Modifier = Modifier) {
    ChoiceTile(selected, onClick, modifier, height = 44.dp) {
        Text(text, color = if (selected) C.Text else C.Muted, fontSize = 14.sp, textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth(), maxLines = 1)
    }
}

/** A day of the week to switch on or off: lime when on. */
@Composable
fun DayToggle(text: String, on: Boolean, onClick: () -> Unit, modifier: Modifier = Modifier) {
    Box(
        modifier.height(48.dp).clip(R14).background(if (on) C.Lime else C.Card).clickable(role = Role.Checkbox, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) { Text(text, color = if (on) C.Bg else C.Muted, fontWeight = FontWeight.SemiBold, fontSize = 15.sp) }
}

@Composable
fun StatTile(label: String, value: String, modifier: Modifier = Modifier, color: Color = C.Card) {
    Column(modifier.clip(R14).background(color).padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(label, fontSize = 12.sp, color = C.Muted, maxLines = 1)
        Text(value, style = Display, fontSize = 20.sp, color = C.Text, maxLines = 1)
    }
}

@Composable
fun Badge(text: String, fg: Color = C.GreenText, bg: Color = Color(0xFF1E3A2B)) {
    Text(text, fontSize = 12.sp, color = fg, modifier = Modifier.clip(RoundedCornerShape(999.dp)).background(bg).padding(horizontal = 8.dp, vertical = 3.dp))
}

@Composable
fun ProgressBar(fraction: Float, modifier: Modifier = Modifier, color: Color = C.Lime) {
    Box(modifier.fillMaxWidth().height(8.dp).clip(RoundedCornerShape(4.dp)).background(C.Card2)) {
        Box(Modifier.fillMaxWidth(fraction.coerceIn(0f, 1f)).height(8.dp).background(color))
    }
}

@Composable
fun Dot(color: Color, size: Dp = 10.dp, ring: Color? = null) {
    Box(Modifier.size(size).clip(CircleShape).background(color).then(if (ring != null) Modifier.border(2.dp, ring, CircleShape) else Modifier))
}

/** A square 44 dp button with a drawn icon. */
@Composable
fun IconButton(description: String, onClick: () -> Unit, icon: @Composable () -> Unit) {
    Box(
        Modifier.size(44.dp).clip(RoundedCornerShape(12.dp)).background(C.Card)
            .clickable(role = Role.Button, onClick = onClick).semantics { contentDescription = description },
        contentAlignment = Alignment.Center,
    ) { icon() }
}

@Composable
fun Chevron(left: Boolean = false, color: Color = C.Text, size: Dp = 18.dp) {
    Canvas(Modifier.size(size)) {
        val w = this.size.width; val h = this.size.height
        val x1 = if (left) w * 0.65f else w * 0.35f
        val x2 = if (left) w * 0.3f else w * 0.7f
        val st = Stroke(width = 2.dp.toPx(), cap = StrokeCap.Round)
        drawLine(color, Offset(x1, h * 0.15f), Offset(x2, h * 0.5f), st.width, StrokeCap.Round)
        drawLine(color, Offset(x2, h * 0.5f), Offset(x1, h * 0.85f), st.width, StrokeCap.Round)
    }
}

@Composable
fun GearIcon(color: Color = C.Text) {
    Canvas(Modifier.size(22.dp)) {
        val c = center; val r = size.minDimension / 2
        val w = 1.8.dp.toPx()
        drawCircle(color, r * 0.28f, c, style = Stroke(w))
        for (i in 0 until 8) {
            val a = Math.toRadians(i * 45.0)
            val dx = Math.cos(a).toFloat(); val dy = Math.sin(a).toFloat()
            drawLine(color, Offset(c.x + dx * r * 0.55f, c.y + dy * r * 0.55f), Offset(c.x + dx * r * 0.92f, c.y + dy * r * 0.92f), w, StrokeCap.Round)
        }
    }
}

/** A row in a settings-like list: title, small text under it and something on the right. */
@Composable
fun ListRow(title: String, sub: String? = null, onClick: (() -> Unit)? = null, trailing: @Composable RowScope.() -> Unit = { if (onClick != null) Chevron(color = C.Muted, size = 14.dp) }) {
    Row(
        Modifier.fillMaxWidth().then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier).padding(horizontal = 16.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(title, fontSize = 15.sp, color = C.Text)
            sub?.let { Text(it, fontSize = 13.sp, color = C.Muted) }
        }
        trailing()
    }
}

@Composable
fun Divider() = Box(Modifier.fillMaxWidth().height(1.dp).background(C.Line))

/** A group of [ListRow]s on one card, with lines between them. */
@Composable
fun ListCard(rows: List<@Composable () -> Unit>) {
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(C.Card)) {
        rows.forEachIndexed { i, r -> if (i > 0) Divider(); r() }
    }
}

/**
 * A wheel to pick one of [count] values by scrolling, like a phone's time picker. The middle
 * row is the chosen one.
 */
@Composable
fun Wheel(count: Int, selected: Int, onSelect: (Int) -> Unit, label: (Int) -> String, modifier: Modifier = Modifier, description: String = "") {
    val itemH = 44.dp
    val state = rememberLazyListState(initialFirstVisibleItemIndex = selected.coerceIn(0, count - 1))
    val fling = rememberSnapFlingBehavior(state)
    // The latest callback: the other wheels' values are baked into it, so a stale one would
    // write back old hours when only the minutes moved.
    val select by rememberUpdatedState(onSelect)
    val halfItemPx = with(LocalDensity.current) { itemH.toPx() / 2 }
    val centred by remember { derivedStateOf { state.firstVisibleItemIndex + if (state.firstVisibleItemScrollOffset > halfItemPx) 1 else 0 } }
    LaunchedEffect(state) {
        snapshotFlow { state.isScrollInProgress to centred }
            .filter { !it.first }
            .distinctUntilChanged()
            .collect { select(it.second.coerceIn(0, count - 1)) }
    }
    LaunchedEffect(selected) { if (!state.isScrollInProgress && centred != selected) state.scrollToItem(selected.coerceIn(0, count - 1)) }
    Box(modifier.height(itemH * 5).semantics { contentDescription = "$description ${label(centred.coerceIn(0, count - 1))}" }, contentAlignment = Alignment.Center) {
        Box(Modifier.fillMaxWidth().height(itemH).clip(RoundedCornerShape(12.dp)).background(C.Card2))
        LazyColumn(state = state, flingBehavior = fling, contentPadding = PaddingValues(vertical = itemH * 2), modifier = Modifier.fillMaxSize()) {
            items(count) { i ->
                Box(Modifier.fillMaxWidth().height(itemH), contentAlignment = Alignment.Center) {
                    val d = Math.abs(i - centred)
                    Text(
                        label(i),
                        style = Display,
                        fontSize = if (d == 0) 24.sp else 20.sp,
                        color = when (d) { 0 -> C.Text; 1 -> C.Muted; else -> C.Dim },
                    )
                }
            }
        }
    }
}

/**
 * A time as wheels: hours and minutes, and seconds when [seconds] is true. [onChange] gets the
 * total in seconds.
 */
@Composable
fun TimeWheels(valueSec: Double, onChange: (Double) -> Unit, seconds: Boolean = false, maxHours: Int = 6) {
    val t = valueSec.toLong().coerceAtLeast(0)
    val h = (t / 3600).toInt(); val m = ((t / 60) % 60).toInt(); val s = (t % 60).toInt()
    fun emit(hh: Int, mm: Int, ss: Int) = onChange((hh * 3600 + mm * 60 + ss).toDouble())
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        Wheel(maxHours + 1, h, { emit(it, m, s) }, { "$it" }, Modifier.weight(1f), stringResource(R.string.ui_hours))
        Text(":", style = Display, fontSize = 24.sp, color = C.Muted)
        Wheel(60, m, { emit(h, it, s) }, { it.toString().padStart(2, '0') }, Modifier.weight(1f), stringResource(R.string.ui_minutes))
        if (seconds) {
            Text(":", style = Display, fontSize = 24.sp, color = C.Muted)
            Wheel(60, s, { emit(h, m, it) }, { it.toString().padStart(2, '0') }, Modifier.weight(1f), stringResource(R.string.ui_seconds))
        }
    }
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        listOfNotNull(stringResource(R.string.ui_h_short), stringResource(R.string.ui_min_short), if (seconds) stringResource(R.string.ui_s_short) else null).forEach {
            Text(it, fontSize = 12.sp, color = C.Muted, textAlign = TextAlign.Center, modifier = Modifier.weight(1f))
        }
    }
}

/** A number with − and + buttons, for kilometres and the like. */
@Composable
fun Stepper(label: String, value: Double, step: Double, unit: String, onChange: (Double) -> Unit, min: Double = 0.0, max: Double = 300.0) {
    Row(Modifier.fillMaxWidth().clip(R14).background(C.Card).padding(horizontal = 16.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(label, fontSize = 15.sp, color = C.Text, modifier = Modifier.weight(1f))
        IconButton(stringResource(R.string.common_less), { onChange((value - step).coerceAtLeast(min)) }) { Text("−", fontSize = 22.sp, color = C.Text) }
        Text("${fmtNum(value)} $unit", style = Display, fontSize = 18.sp, color = C.Text, textAlign = TextAlign.Center, modifier = Modifier.width(84.dp))
        IconButton(stringResource(R.string.common_more), { onChange((value + step).coerceAtMost(max)) }) { Text("+", fontSize = 22.sp, color = C.Text) }
    }
}

/** A workout in a list: colour bar, day, title, distance and time, and its state. */
@Composable
fun WorkoutRow(w: Workout, onClick: () -> Unit, showDate: Boolean = true) {
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(C.Card).clickable(onClick = onClick).padding(14.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Box(Modifier.width(4.dp).height(40.dp).clip(RoundedCornerShape(2.dp)).background(typeColor(w.type)))
        Column(Modifier.weight(1f)) {
            if (showDate) Text(fmtDate(w.date), fontSize = 12.sp, color = C.Muted)
            Text(w.title, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = if (w.skipped != null) C.Muted else C.Text, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Text("${typeLabel(w.type)} · ${fmtKm(w.plannedKm)} · ${Durations.formatDuration(w.estDurationSec)}", fontSize = 13.sp, color = C.Muted)
        }
        WorkoutState(w)
    }
}

@Composable
fun WorkoutState(w: Workout) {
    when {
        w.completedActivityId != null -> Badge(stringResource(R.string.badge_done))
        w.skipped != null -> Badge(stringResource(R.string.badge_skipped), C.Muted, C.Card2)
        w.garmin != null -> Badge(stringResource(R.string.badge_on_watch), C.Lime, Color(0xFF2B3316))
    }
}
