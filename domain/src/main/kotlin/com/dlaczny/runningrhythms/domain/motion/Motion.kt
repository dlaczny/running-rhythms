package com.dlaczny.runningrhythms.domain.motion

import kotlin.math.max
import kotlin.math.min

/** A pose, how long it takes to get there from the one before and how long it is held (seconds). */
internal data class Key(val pose: Pose, val move: Float, val hold: Float) {
    /** A pose passed through without stopping. */
    val via: Boolean get() = hold == 0f
}

/** One exercise as a loop of key poses. Everything is computed from numbers, so it needs no files or network. */
class Motion internal constructor(
    val view: View,
    keys: List<Key>,
    val muscles: Set<Muscle>,
    private val props: List<Prop> = emptyList(),
) {
    private val keys: List<Key> = align(keys, view)

    /** Length of one loop, seconds. */
    val duration: Float = keys.sumOf { (it.move + it.hold).toDouble() }.toFloat()

    /** The moment that shows the exercise best as a still picture: the first pose it stops in after the start. */
    val still: Float = run {
        var t = keys[0].hold
        for (i in 1 until keys.size) { t += keys[i].move; if (!keys[i].via) break; t += keys[i].hold }
        t % duration
    }

    fun joints(time: Float): Joints = solve(poseAt(time), view)

    /** The picture at [time] seconds; time runs on, the loop repeats. */
    fun shapes(time: Float): List<Shape> = Painter(joints(time), muscles).paint(props.filter { it.behind }, props.filter { !it.behind })

    private fun poseAt(time: Float): Pose {
        var t = time % duration
        if (t < 0) t += duration
        // The loop starts in the first pose; the way back to it closes the loop.
        for (i in keys.indices) {
            val k = keys[i]
            if (t < k.hold) return k.pose
            t -= k.hold
            val next = keys[(i + 1) % keys.size]
            if (t < next.move) return between(k.pose, next.pose, ease(t / next.move, k.via, next.via))
            t -= next.move
        }
        return keys[0].pose
    }

    /** The part of the scene the whole loop needs. */
    val bounds: Box by lazy {
        var x1 = Float.MAX_VALUE; var y1 = 0f; var x2 = -Float.MAX_VALUE; var y2 = 0f
        var t = 0f
        while (t <= duration) {
            for (s in shapes(t)) when (s) {
                is Capsule -> if (s.paint != Paint.HALO) {
                    x1 = min(x1, min(s.a.x - s.ra, s.b.x - s.rb)); x2 = max(x2, max(s.a.x + s.ra, s.b.x + s.rb))
                    y1 = min(y1, min(s.a.y - s.ra, s.b.y - s.rb)); y2 = max(y2, max(s.a.y + s.ra, s.b.y + s.rb))
                }
                is Box -> { x1 = min(x1, s.min.x); x2 = max(x2, s.max.x); if (s.paint != Paint.PROP_DARK) y2 = max(y2, s.max.y) }
            }
            t += 0.1f
        }
        Box(Pt(x1, y1), Pt(x2, y2), 0f, Paint.FLOOR)
    }

    /** How the whole loop fits its picture. */
    val frame: Frame by lazy { Frame(this) }

    companion object {
        private fun ease(x: Float, fromVia: Boolean, toVia: Boolean): Float = when {
            fromVia && toVia -> x
            toVia -> x * x * (2 - x)
            fromVia -> { val r = 1 - x; 1 - r * r * (2 - r) }
            else -> x * x * (3 - 2 * x)
        }

        private fun between(a: Pose, b: Pose, t: Float): Pose = Pose(
            lerp(a.hip, b.hip, t), lerp(a.torso, b.torso, t),
            a.legs.indices.map { mix(a.legs[it], b.legs[it], t) }, a.arms.indices.map { mix(a.arms[it], b.arms[it], t) },
            lerp(a.arch, b.arch, t), lerp(a.head, b.head, t),
            if (a.prop != null && b.prop != null) lerp(a.prop, b.prop, t) else a.prop,
        )

        private fun mix(a: Limb, b: Limb, t: Float) = Limb(
            if (a.end != null && b.end != null) lerp(a.end, b.end, t) else null,
            lerp(a.angle, b.angle, t), lerp(a.reach, b.reach, t),
            if (a.mid != null && b.mid != null) lerp(a.mid, b.mid, t) else null,
            if (a.pitch != null && b.pitch != null) lerp(a.pitch, b.pitch, t) else null,
            lerp(a.splay, b.splay, t),
        )

        /**
         * Makes the keys comparable: a limb that swings from the hip or shoulder in one key does so in all,
         * a pinned knee or elbow is pinned in all, and feet turn the short way round.
         */
        private fun align(keys: List<Key>, view: View): List<Key> {
            val solved = keys.map { solve(it.pose, view) }
            fun limbs(get: (Pose) -> List<Limb>, roots: (Joints) -> List<Pt>, mids: (Joints) -> List<Pt>, ends: (Joints) -> List<Pt>, feet: Boolean): List<List<Limb>> {
                val per = (0..1).map { i ->
                    val ls = keys.map { get(it.pose)[i] }
                    val swing = ls.any { it.end == null }
                    val pinned = ls.any { it.mid != null }
                    val turn = feet && ls.any { it.pitch != null }
                    var lastAngle: Float? = null
                    var lastPitch: Float? = null
                    ls.mapIndexed { k, l ->
                        var r = l
                        if (swing) {
                            val v = ends(solved[k])[i] - roots(solved[k])[i]
                            var a = if (l.end == null) l.angle else downAngle(v)
                            if (l.end != null) lastAngle?.let { a = nearAngle(a, it) }
                            lastAngle = a
                            r = r.copy(end = null, angle = a, reach = if (l.end == null) l.reach else v.length)
                        }
                        if (pinned) r = r.copy(mid = mids(solved[k])[i])
                        if (turn) { val p = solved[k].feet[i]; val q = lastPitch?.let { nearAngle(p, it) } ?: p; lastPitch = q; r = r.copy(pitch = q) }
                        r
                    }
                }
                return keys.indices.map { k -> per.map { it[k] } }
            }
            val legs = limbs({ it.legs }, { it.hips }, { it.knees }, { it.ankles }, true)
            val arms = limbs({ it.arms }, { it.shoulders }, { it.elbows }, { it.hands }, false)
            return keys.mapIndexed { i, k -> k.copy(pose = k.pose.copy(legs = legs[i], arms = arms[i])) }
        }
    }
}

/** Fits a motion into a picture: the same figure size everywhere unless the exercise needs more room. */
class Frame(motion: Motion, val width: Float = WIDTH, val height: Float = HEIGHT) {
    val scale: Float
    private val dx: Float
    private val dy: Float

    init {
        val b = motion.bounds
        val w = b.max.x - b.min.x
        val h = b.max.y - b.min.y
        scale = min(MAX_SCALE, min((width - 2 * MARGIN) / w, (height - 2 * MARGIN) / h))
        dx = width / 2 - (b.min.x + b.max.x) / 2 * scale
        // Low exercises sit a little below the middle instead of at the bottom edge.
        val spare = height - 2 * MARGIN - h * scale
        dy = height - MARGIN - spare * 0.42f + b.min.y * scale
    }

    /** Picture coordinates (y down) of a scene point. */
    fun x(p: Pt) = p.x * scale + dx
    fun y(p: Pt) = dy - p.y * scale

    companion object {
        const val WIDTH = 200f
        const val HEIGHT = 168f
        const val MARGIN = 9f
        const val MAX_SCALE = 1.12f
    }
}
