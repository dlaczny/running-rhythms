package com.dlaczny.runningrhythms.domain.motion

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin
import kotlin.math.sqrt

// The exercise figure: a small skeleton with fixed bone lengths. A pose says where the hips are, how the
// torso leans and where feet and hands go; knees and elbows follow from the bone lengths. The result is a
// list of plain shapes, so any canvas can draw it. Units: about 1 cm, y points up, the floor is y = 0.

/** A point or a vector. */
data class Pt(val x: Float, val y: Float) {
    operator fun plus(o: Pt) = Pt(x + o.x, y + o.y)
    operator fun minus(o: Pt) = Pt(x - o.x, y - o.y)
    operator fun times(k: Float) = Pt(x * k, y * k)
    val length: Float get() = hypot(x, y)
    fun unit(): Pt { val l = length; return if (l < 1e-4f) Pt(0f, -1f) else Pt(x / l, y / l) }
    /** Turned 90° counter-clockwise. */
    fun ccw() = Pt(-y, x)
    /** Turned 90° clockwise. */
    fun cw() = Pt(y, -x)
}

internal fun pt(x: Number, y: Number) = Pt(x.toFloat(), y.toFloat())
internal fun lerp(a: Float, b: Float, t: Float) = a + (b - a) * t
internal fun lerp(a: Pt, b: Pt, t: Float) = Pt(lerp(a.x, b.x, t), lerp(a.y, b.y, t))
private fun rad(deg: Float) = (deg * PI / 180).toFloat()

/** The direction [deg] degrees clockwise from straight up. */
internal fun up(deg: Float) = Pt(sin(rad(deg)), cos(rad(deg)))
/** The direction [deg] degrees from straight down towards the front (right): 90 is forward, 180 is up. */
internal fun down(deg: Float) = Pt(sin(rad(deg)), -cos(rad(deg)))
/** The angle of [v] as [down] counts it. */
internal fun downAngle(v: Pt) = (atan2(v.x, -v.y) * 180 / PI).toFloat()
/** [a] plus or minus whole turns, as close as possible to [near]. */
internal fun nearAngle(a: Float, near: Float): Float { var r = a; while (r - near > 180f) r -= 360f; while (r - near < -180f) r += 360f; return r }

enum class View { SIDE, FRONT }

enum class Muscle {
    QUADS, HAMSTRINGS, GLUTES, HIP_SIDE, ADDUCTORS, HIP_FLEXORS, CALVES, SHINS,
    CORE, OBLIQUES, LOWER_BACK, UPPER_BACK, CHEST, SHOULDERS, ARMS,
}

/** What a shape is, so the drawing side can colour it. */
enum class Paint { BODY, BODY_FAR, MUSCLE, MUSCLE_FAR, SHOE, SHOE_FAR, HALO, FLOOR, PROP, PROP_DARK, BAND }

sealed interface Shape { val paint: Paint }

/** A round-ended bar from [a] to [b] that may get thinner; a circle when both ends are the same. */
data class Capsule(val a: Pt, val b: Pt, val ra: Float, val rb: Float, override val paint: Paint) : Shape

/** An upright box from the lower left to the upper right corner. */
data class Box(val min: Pt, val max: Pt, val corner: Float, override val paint: Paint) : Shape

object Bones {
    const val THIGH = 37f
    const val SHIN = 37f
    const val TORSO = 44f
    const val UPPER_ARM = 25f
    const val FOREARM = 23f
    const val NECK = 21.5f
    const val HEAD = 9.5f
    /** Ankle height of a flat foot. */
    const val ANKLE = 6f
    /** Half the hip and shoulder widths, seen from the front. */
    const val HIP_W = 6.5f
    const val SHOULDER_W = 13f
}

/**
 * Where an arm or a leg ends. Either a place in the scene ([end]), or an [angle] and [reach] from the
 * shoulder or hip, which moves on an arc. [mid] pins the knee or elbow for limbs that point at the viewer.
 */
internal data class Limb(
    val end: Pt? = null,
    val angle: Float = 0f,
    val reach: Float = 0f,
    val mid: Pt? = null,
    /** Foot: degrees the heel is lifted from flat; null keeps the foot at a right angle to the shin. */
    val pitch: Float? = null,
    /** How far the knee or elbow sticks out sideways, 0–1 (less when it points at the viewer). */
    val splay: Float = 1f,
)

/** Leg 0 / arm 0 are the near ones (seen from the side) or those on the right of the picture (from the front). */
internal data class Pose(
    val hip: Pt,
    /** Torso lean, degrees clockwise from upright: 90 is face down with the head to the right, −90 on the back. */
    val torso: Float,
    val legs: List<Limb>,
    val arms: List<Limb>,
    /** Rounds (+) or hollows (−) the back. */
    val arch: Float = 0f,
    /** Head tilt against the torso, + is forward. */
    val head: Float = 0f,
    /** Where a movable prop (the roller) is. */
    val prop: Pt? = null,
)

/** The skeleton of one moment, all joints in place. */
class Joints internal constructor(
    val hip: Pt, val mid: Pt, val shoulder: Pt, val headAt: Pt, val headDir: Pt,
    val hips: List<Pt>, val shoulders: List<Pt>,
    val knees: List<Pt>, val ankles: List<Pt>, val feet: List<Float>,
    val elbows: List<Pt>, val hands: List<Pt>,
    val prop: Pt?,
    /** How far the limbs fall short of their targets; 0 in a well-made pose. */
    val miss: Float,
    val view: View,
)

/** The middle joint of a two-bone limb from [a] to [b]; [side] +1 bends to the left of the direction a→b. */
private fun joint(a: Pt, b: Pt, l1: Float, l2: Float, side: Float): Pt {
    val d = b - a
    val len = d.length.coerceIn(abs(l1 - l2) + 0.01f, l1 + l2 - 0.001f)
    val u = d.unit()
    val along = (l1 * l1 - l2 * l2 + len * len) / (2 * len)
    // A nearly straight limb is drawn straight: a bone 1% short of its length sticks out by 6 cm otherwise.
    val straight = ((1 - len / (l1 + l2)) / 0.05f).coerceIn(0f, 1f)
    val h = sqrt((l1 * l1 - along * along).coerceAtLeast(0f)) * straight
    return a + u * along + u.ccw() * (h * side)
}

internal fun solve(p: Pose, view: View): Joints {
    val dir = up(p.torso)
    val shoulder = p.hip + dir * Bones.TORSO
    val mid = (p.hip + shoulder) * 0.5f - dir.cw() * p.arch
    // With a rounded back the neck leaves along the upper half of the spine.
    val chestDir = (shoulder - mid).unit()
    val lean = (atan2(chestDir.x, chestDir.y) * 180 / PI).toFloat()
    val headDir = up(lean + p.head)
    val side = dir.cw()
    val front = view == View.FRONT
    val hips = listOf(1f, -1f).map { if (front) p.hip + side * (it * Bones.HIP_W) else p.hip }
    val shoulders = listOf(1f, -1f).map { if (front) shoulder + side * (it * Bones.SHOULDER_W) else shoulder }
    var miss = 0f
    fun place(root: Pt, l: Limb, l1: Float, l2: Float, bend: Float): Pair<Pt, Pt> {
        val want = l.end ?: (root + down(l.angle) * l.reach)
        if (l.mid != null) return l.mid to want
        val d = want - root
        val max = l1 + l2
        val end = if (d.length > max) { miss = maxOf(miss, d.length - max); root + d.unit() * max } else want
        return joint(root, end, l1, l2, bend * l.splay) to end
    }
    val legs = p.legs.mapIndexed { i, l -> place(hips[i], l, Bones.THIGH, Bones.SHIN, if (front && i == 1) -1f else 1f) }
    val arms = p.arms.mapIndexed { i, l -> place(shoulders[i], l, Bones.UPPER_ARM, Bones.FOREARM, if (front && i == 0) 1f else -1f) }
    val feet = p.legs.mapIndexed { i, l ->
        l.pitch ?: run { val f = (legs[i].second - legs[i].first).unit().ccw(); (-atan2(f.y, f.x) * 180 / PI).toFloat() }
    }
    return Joints(
        p.hip, mid, shoulder, shoulder + headDir * Bones.NECK, headDir, hips, shoulders,
        legs.map { it.first }, legs.map { it.second }, feet, arms.map { it.first }, arms.map { it.second }, p.prop, miss, view,
    )
}

/** Turns joints into shapes, back to front. */
internal class Painter(private val j: Joints, private val muscles: Set<Muscle>) {
    private val out = ArrayList<Shape>(64)
    private val front = j.view == View.FRONT
    private val u = (j.shoulder - j.hip).unit()
    private val f = u.cw()

    fun paint(back: List<Prop>, over: List<Prop>): List<Shape> {
        back.forEach { it.draw(j, out) }
        if (front) {
            leg(1); leg(0); torsoFront(); arm(1); arm(0)
        } else {
            arm(1); leg(1); torsoSide(); leg(0); arm(0)
        }
        over.forEach { it.draw(j, out) }
        return out
    }

    private fun bar(a: Pt, b: Pt, ra: Float, rb: Float, p: Paint) { out += Capsule(a, b, ra, rb, p) }

    /** A muscle along the bone a→b, from share [s] to [e], moved sideways by [off] along [n]. */
    private fun muscle(a: Pt, b: Pt, s: Float, e: Float, n: Pt, off: Float, ra: Float, rb: Float, far: Boolean) =
        bar(lerp(a, b, s) + n * off, lerp(a, b, e) + n * (off * 0.8f), ra, rb, if (far) Paint.MUSCLE_FAR else Paint.MUSCLE)

    private fun leg(i: Int) {
        val far = !front && i == 1
        val h = j.hips[i]; val k = j.knees[i]; val a = j.ankles[i]
        val body = if (far) Paint.BODY_FAR else Paint.BODY
        if (!far) { bar(h, k, 9f, 7f, Paint.HALO); bar(k, a, 6.8f, 5f, Paint.HALO) }
        foot(i, far)
        bar(h, k, 7.8f, 5.6f, body)
        bar(k, a, 5.4f, 3.6f, body)
        val out1 = if (front && i == 1) -1f else 1f
        val tf = (k - h).unit().ccw() * out1
        val sf = (a - k).unit().ccw() * out1
        if (front) {
            // From the front: the outside of the hip, the inside of the thigh.
            if (Muscle.QUADS in muscles) muscle(h, k, 0.2f, 0.88f, tf, 0.6f, 4.8f, 3.2f, false)
            if (Muscle.HIP_SIDE in muscles || Muscle.GLUTES in muscles) muscle(h, k, -0.08f, 0.32f, tf, 3.4f, 4f, 2.6f, false)
            if (Muscle.ADDUCTORS in muscles) muscle(h, k, 0.14f, 0.72f, tf, -3f, 3.6f, 2.4f, false)
            if (Muscle.CALVES in muscles) muscle(k, a, 0.1f, 0.5f, sf, 0.4f, 3.6f, 2.6f, false)
        } else {
            if (Muscle.QUADS in muscles) muscle(h, k, 0.2f, 0.9f, tf, 2.5f, 4.4f, 2.8f, far)
            if (Muscle.HAMSTRINGS in muscles) muscle(h, k, 0.22f, 0.92f, tf, -2.7f, 4.2f, 2.6f, far)
            if (Muscle.CALVES in muscles) muscle(k, a, 0.08f, 0.52f, sf, -1.9f, 3.4f, 2.2f, far)
            if (Muscle.SHINS in muscles) muscle(k, a, 0.14f, 0.72f, sf, 2.1f, 2.4f, 1.6f, far)
            if (Muscle.HIP_FLEXORS in muscles) bar(j.hip + u * 7f + f * 3.6f, lerp(h, k, 0.3f) + tf * 3.4f, 3f, 2.8f, if (far) Paint.MUSCLE_FAR else Paint.MUSCLE)
            if (Muscle.GLUTES in muscles) bar(j.hip + u * 2.5f - f * 3f, lerp(h, k, 0.16f) - tf * 3f, 5.2f, 4.4f, if (far) Paint.MUSCLE_FAR else Paint.MUSCLE)
            else if (Muscle.HIP_SIDE in muscles) bar(j.hip + u * 2f, lerp(h, k, 0.14f), 5f, 4.2f, if (far) Paint.MUSCLE_FAR else Paint.MUSCLE)
        }
    }

    private fun foot(i: Int, far: Boolean) {
        val shoe = if (far) Paint.SHOE_FAR else Paint.SHOE
        val a = j.ankles[i]
        if (front) {
            val s = (a - j.knees[i]).unit()
            val o = s.ccw() * (if (i == 1) -1f else 1f)
            bar(a + s * 1.5f, a + s * 2.4f + o * 3.2f, 4f, 3.5f, shoe)
            return
        }
        val fwd = Pt(cos(rad(-j.feet[i])), sin(rad(-j.feet[i])))
        val dn = fwd.cw()
        bar(a + dn * 3f - fwd * 3.2f, a + dn * 3.4f + fwd * 11f, 3.4f, 2.5f, shoe)
        bar(a, a + dn * 2.4f + fwd * 4f, 3.7f, 3f, shoe)
    }

    private fun arm(i: Int) {
        val far = !front && i == 1
        val s = j.shoulders[i]; val e = j.elbows[i]; val h = j.hands[i]
        val body = if (far) Paint.BODY_FAR else Paint.BODY
        // The upper arm starts inside the chest, so its halo leaves the shoulder whole.
        if (!far) { bar(lerp(s, e, 0.12f), e, 6.2f, 5.2f, Paint.HALO); bar(e, h, 5f, 4.2f, Paint.HALO) }
        bar(s, e, 5f, 3.9f, body)
        bar(e, h, 3.8f, 2.9f, body)
        bar(h, h + (h - e).unit() * 1.6f, 3.4f, 3f, body)
        if (Muscle.SHOULDERS in muscles) bar(s, lerp(s, e, 0.28f), 4.2f, 3f, if (far) Paint.MUSCLE_FAR else Paint.MUSCLE)
        if (Muscle.ARMS in muscles) muscle(s, e, 0.3f, 0.85f, (e - s).unit().ccw(), -0.8f, 3.2f, 2.4f, far)
    }

    private fun spine(t: Float) = if (t < 0.5f) lerp(j.hip, j.mid, t * 2) else lerp(j.mid, j.shoulder, t * 2 - 1)

    private fun head() {
        bar(j.shoulder, j.headAt, 4f, 3.8f, Paint.BODY)
        bar(j.headAt, j.headAt, Bones.HEAD, Bones.HEAD, Paint.BODY)
        // A nose tells which way the figure looks.
        if (!front) { val n = j.headDir.cw(); bar(j.headAt + n * 7f - j.headDir * 1.2f, j.headAt + n * 9.6f - j.headDir * 1.8f, 2.4f, 1.5f, Paint.BODY) }
    }

    private fun torsoSide() {
        val chest = j.shoulder - u * 2.5f
        bar(j.hip, j.mid, 9.6f, 8.8f, Paint.HALO); bar(j.mid, chest, 8.8f, 9.8f, Paint.HALO)
        head()
        bar(j.hip, j.mid, 8.4f, 7.6f, Paint.BODY)
        bar(j.mid, chest, 7.6f, 8.6f, Paint.BODY)
        fun m(s: Float, e: Float, off: Float, r: Float) = bar(spine(s) + f * off, spine(e) + f * off, r, r, Paint.MUSCLE)
        if (Muscle.CORE in muscles) m(0.2f, 0.62f, 3.4f, 3.6f)
        if (Muscle.OBLIQUES in muscles) m(0.24f, 0.56f, 0.4f, 4f)
        if (Muscle.LOWER_BACK in muscles) m(0.18f, 0.55f, -3.8f, 3.2f)
        if (Muscle.UPPER_BACK in muscles) m(0.58f, 0.9f, -4.2f, 3.7f)
        if (Muscle.CHEST in muscles) m(0.72f, 0.88f, 4.2f, 3.8f)
    }

    private fun torsoFront() {
        fun side(t: Float, w: Float) = lerp(j.hip, j.shoulder, t) + f * w
        head()
        bar(side(0.96f, -10f), side(0.96f, 10f), 5.6f, 5.6f, Paint.BODY)
        for (s in listOf(-1f, 1f)) { bar(side(0.92f, 8.5f * s), side(0.45f, 4.6f * s), 6.4f, 6f, Paint.BODY); bar(side(0.45f, 4.6f * s), side(0.02f, 5f * s), 6f, 7f, Paint.BODY) }
        bar(side(0.05f, 0f), side(0.9f, 0f), 7f, 8f, Paint.BODY)
        if (Muscle.CORE in muscles) bar(side(0.2f, 0f), side(0.6f, 0f), 4.4f, 4.4f, Paint.MUSCLE)
        if (Muscle.OBLIQUES in muscles) for (s in listOf(-1f, 1f)) bar(side(0.22f, 6.8f * s), side(0.56f, 6.6f * s), 3.3f, 3.1f, Paint.MUSCLE)
        if (Muscle.CHEST in muscles) for (s in listOf(-1f, 1f)) bar(side(0.8f, 4f * s), side(0.82f, 7f * s), 4f, 4f, Paint.MUSCLE)
    }
}

/** Things around the figure. */
internal sealed interface Prop {
    val behind: Boolean get() = true
    fun draw(j: Joints, out: MutableList<Shape>)

    data class Wall(val x: Float, val height: Float = 150f, val left: Boolean = false) : Prop {
        override fun draw(j: Joints, out: MutableList<Shape>) {
            out += if (left) Box(Pt(x - 5f, 0f), Pt(x, height), 2f, Paint.PROP_DARK) else Box(Pt(x, 0f), Pt(x + 5f, height), 2f, Paint.PROP_DARK)
        }
    }

    /** A step, bench or sturdy box. */
    data class Step(val x1: Float, val x2: Float, val height: Float) : Prop {
        override fun draw(j: Joints, out: MutableList<Shape>) {
            out += Box(Pt(x1, 0f), Pt(x2, height), 3f, Paint.PROP_DARK)
            out += Box(Pt(x1, height - 4f), Pt(x2, height), 2f, Paint.PROP)
        }
    }

    data object Roller : Prop {
        const val R = 8f
        override fun draw(j: Joints, out: MutableList<Shape>) {
            val c = j.prop ?: return
            out += Capsule(c, c, R, R, Paint.PROP)
            out += Capsule(c, c, R - 3.4f, R - 3.4f, Paint.PROP_DARK)
            // A mark on the rim shows it turning.
            val a = -c.x / R
            val m = Pt(sin(a), cos(a)) * (R - 1.7f)
            out += Capsule(c + m, c + m, 1.1f, 1.1f, Paint.PROP_DARK)
        }
    }

    /** A loop band just above the knees. */
    data object MiniBand : Prop {
        override val behind get() = false
        override fun draw(j: Joints, out: MutableList<Shape>) {
            val p = (0..1).map { lerp(j.hips[it], j.knees[it], 0.78f) }
            out += Capsule(p[0], p[1], 2f, 2f, Paint.BAND)
            for (i in 0..1) { val n = (j.knees[i] - j.hips[i]).unit().ccw() * 6.2f; if (j.view == View.FRONT || i == 0) out += Capsule(p[i] - n, p[i] + n, 2f, 2f, Paint.BAND) }
        }
    }

    /** A long band from under the near foot (or both feet) to the hands. */
    data class LongBand(val aroundSole: Boolean = false) : Prop {
        override val behind get() = false
        override fun draw(j: Joints, out: MutableList<Shape>) {
            val a = j.ankles[0]
            val fwd = Pt(cos(rad(-j.feet[0])), sin(rad(-j.feet[0])))
            val from = a + fwd.cw() * 6.2f + fwd * 5f
            val h = j.hands[0]
            if (aroundSole) out += Capsule(from - fwd * 3f, from + fwd * 3f, 1.6f, 1.6f, Paint.BAND)
            out += Capsule(from, h, 1.3f, 1.3f, Paint.BAND)
            out += Capsule(h, h, 2.6f, 2.6f, Paint.BAND)
        }
    }

    /** A dumbbell in the near hand, or one in each. [angle]: 0 lies level, 90 stands up. */
    data class Dumbbell(val both: Boolean = true, val angle: Float = 0f) : Prop {
        override val behind get() = false
        override fun draw(j: Joints, out: MutableList<Shape>) {
            val d = Pt(cos(rad(angle)), sin(rad(angle)))
            val h = j.hands[0] + (j.hands[0] - j.elbows[0]).unit() * 1.5f
            out += Capsule(h - d * 8f, h + d * 8f, 1.5f, 1.5f, Paint.PROP)
            for (s in listOf(-1f, 1f)) out += Capsule(h + d * (7.2f * s) + d.ccw() * 2.6f, h + d * (7.2f * s) - d.ccw() * 2.6f, 2.7f, 2.7f, Paint.PROP)
        }
    }

    data object Kettlebell : Prop {
        override val behind get() = false
        override fun draw(j: Joints, out: MutableList<Shape>) {
            val h = j.hands[0]
            val d = (h - j.shoulders[0]).unit()
            val n = d.ccw()
            val c = h + d * 12f
            out += Capsule(h + n * 4f + d, c + n * 4.6f, 1.6f, 1.6f, Paint.PROP)
            out += Capsule(h - n * 4f + d, c - n * 4.6f, 1.6f, 1.6f, Paint.PROP)
            out += Capsule(h - n * 4f + d, h + n * 4f + d, 1.6f, 1.6f, Paint.PROP)
            out += Capsule(c, c, 7.6f, 7.6f, Paint.PROP)
        }
    }
}
