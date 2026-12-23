package com.dlaczny.runningrhythms.ui

import android.provider.Settings
import androidx.compose.animation.core.withInfiniteAnimationFrameMillis
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.dlaczny.runningrhythms.domain.Equipment
import com.dlaczny.runningrhythms.domain.motion.Box
import com.dlaczny.runningrhythms.domain.motion.Capsule
import com.dlaczny.runningrhythms.domain.motion.Frame
import com.dlaczny.runningrhythms.domain.motion.Motion
import com.dlaczny.runningrhythms.domain.motion.Paint
import com.dlaczny.runningrhythms.domain.motion.Pt
import kotlin.math.abs
import kotlin.math.acos
import kotlin.math.atan2
import kotlin.math.hypot
import kotlin.math.min

/**
 * The figure doing the exercise, in a loop. Working muscles are lime. With [playing] off, or when the phone
 * has animations turned off, it stands still in the pose that shows the exercise best.
 */
@Composable
fun ExerciseFigure(motion: Motion, description: String, modifier: Modifier = Modifier, ground: Color = C.Card, playing: Boolean = true) {
    val context = LocalContext.current
    val allowed = remember { Settings.Global.getFloat(context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) > 0f }
    var time by remember(motion) { mutableFloatStateOf(motion.still) }
    LaunchedEffect(motion, playing, allowed) {
        if (!playing || !allowed) return@LaunchedEffect
        val from = time
        var start = -1L
        while (true) withInfiniteAnimationFrameMillis { now ->
            if (start < 0) start = now
            time = (from + (now - start) / 1000f) % motion.duration
        }
    }
    val path = remember { Path() }
    Canvas(modifier.aspectRatio(Frame.WIDTH / Frame.HEIGHT).semantics { contentDescription = description }) { figure(motion, time, ground, path) }
}

private fun DrawScope.figure(motion: Motion, time: Float, ground: Color, path: Path) {
    val f = motion.frame
    val k = min(size.width / f.width, size.height / f.height)
    val left = (size.width - f.width * k) / 2
    val top = (size.height - f.height * k) / 2
    fun at(p: Pt) = Offset(left + f.x(p) * k, top + f.y(p) * k)
    val r = f.scale * k
    drawRoundRect(C.Line, Offset(left + 8 * k, at(Pt(0f, 0f)).y), Size((f.width - 16) * k, 1.4f * k), CornerRadius(k))
    for (s in motion.shapes(time)) {
        val color = paint(s.paint, ground)
        when (s) {
            is Capsule -> capsule(path, at(s.a), at(s.b), s.ra * r, s.rb * r, color)
            is Box -> {
                val a = at(Pt(s.min.x, s.max.y))
                drawRoundRect(color, a, Size((s.max.x - s.min.x) * r, (s.max.y - s.min.y) * r), CornerRadius(s.corner * r))
            }
        }
    }
}

private fun paint(p: Paint, ground: Color): Color = when (p) {
    Paint.BODY -> Color(0xFFE9EDF0)
    Paint.BODY_FAR -> Color(0xFF78828D)
    Paint.MUSCLE -> C.Lime
    Paint.MUSCLE_FAR -> lerp(C.Lime, ground, 0.42f)
    Paint.SHOE -> C.Blue
    Paint.SHOE_FAR -> lerp(C.Blue, ground, 0.45f)
    Paint.HALO -> ground
    Paint.FLOOR -> C.Line
    Paint.PROP -> Color(0xFF8A94A0)
    Paint.PROP_DARK -> Color(0xFF3A424B)
    Paint.BAND -> C.Orange
}

/** A bar with round ends of radius [ra] and [rb]. */
private fun DrawScope.capsule(path: Path, a: Offset, b: Offset, ra: Float, rb: Float, color: Color) {
    val d = hypot(b.x - a.x, b.y - a.y)
    if (d <= abs(ra - rb) + 0.01f) { drawCircle(color, maxOf(ra, rb), if (ra >= rb) a else b); return }
    val dir = Math.toDegrees(atan2((b.y - a.y).toDouble(), (b.x - a.x).toDouble())).toFloat()
    val open = Math.toDegrees(acos(((ra - rb) / d).toDouble())).toFloat()
    path.rewind()
    path.arcTo(Rect(a, ra), dir + open, 360f - 2 * open, true)
    path.arcTo(Rect(b, rb), dir - open, 2 * open, false)
    path.close()
    drawPath(path, color)
}

/** A small drawing of a piece of equipment. */
@Composable
fun EquipmentIcon(e: Equipment, color: Color, size: Dp = 28.dp) {
    val path = remember { Path() }
    Canvas(Modifier.size(size)) {
        val u = this.size.minDimension / 28f
        fun bar(x1: Float, y1: Float, x2: Float, y2: Float, r: Float) = capsule(path, Offset(x1 * u, y1 * u), Offset(x2 * u, y2 * u), r * u, r * u, color)
        fun ring(x: Float, y: Float, w: Float, h: Float, line: Float) = drawOval(color, Offset((x - w / 2) * u, (y - h / 2) * u), Size(w * u, h * u), style = androidx.compose.ui.graphics.drawscope.Stroke(line * u))
        when (e) {
            Equipment.MINI_BAND -> ring(14f, 14f, 22f, 12f, 3.4f)
            Equipment.LONG_BAND -> { ring(14f, 14f, 9f, 23f, 2.2f); bar(9.5f, 14f, 9.5f, 14f, 2.2f); bar(18.5f, 14f, 18.5f, 14f, 2.2f) }
            Equipment.DUMBBELLS -> { bar(5f, 14f, 23f, 14f, 1.5f); bar(7f, 9f, 7f, 19f, 2.4f); bar(21f, 9f, 21f, 19f, 2.4f); bar(3f, 12f, 3f, 16f, 1.4f); bar(25f, 12f, 25f, 16f, 1.4f) }
            Equipment.KETTLEBELL -> { bar(14f, 18f, 14f, 18f, 7.6f); bar(9.5f, 12f, 10.5f, 5f, 1.5f); bar(18.5f, 12f, 17.5f, 5f, 1.5f); bar(10.5f, 5f, 17.5f, 5f, 1.5f) }
            Equipment.STEP -> { bar(4f, 10f, 24f, 10f, 2.4f); bar(7f, 12f, 7f, 21f, 1.8f); bar(21f, 12f, 21f, 21f, 1.8f) }
            Equipment.ROLLER -> { ring(8f, 14f, 9f, 14f, 2.2f); bar(8f, 7f, 21f, 7f, 1.1f); bar(8f, 21f, 21f, 21f, 1.1f); drawArc(color, -90f, 180f, false, Offset(16.5f * u, 7f * u), Size(9f * u, 14f * u), style = androidx.compose.ui.graphics.drawscope.Stroke(2.2f * u)) }
        }
    }
}
