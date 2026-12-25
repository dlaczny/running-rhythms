package com.dlaczny.runningrhythms.domain.motion

import com.dlaczny.runningrhythms.domain.motion.Muscle.*
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/**
 * The movements of the exercise catalogue, by exercise id. The figure looks to the right; on its back
 * the head is on the left, face down it is on the right.
 */
object Motions {
    /**
     * The movement of [exerciseId], or null when it has none (an exercise the AI made up). With [singleWeight]
     * exercises made for a pair of weights are shown with one.
     */
    fun of(exerciseId: String?, singleWeight: Boolean = false): Motion? {
        val id = exerciseId ?: return null
        val one = withOneWeight[id].takeIf { singleWeight }
        return cache.getOrPut(if (one != null) "$id/one" else id) { (one ?: all[id])?.invoke() ?: return null }
    }

    val ids: Set<String> get() = all.keys

    private val cache = java.util.concurrent.ConcurrentHashMap<String, Motion>()

    // ---------- words to write poses with ----------

    private const val STAND = 79.3f

    private fun key(move: Number, hold: Number, pose: Pose) = Key(pose, move.toFloat(), hold.toFloat())
    /** A flat foot with the ankle over [x]. */
    private fun foot(x: Number, floor: Number = 0) = Limb(end = pt(x, floor.toFloat() + Bones.ANKLE), pitch = 0f)
    /** A foot standing on its toes at [toe], the heel lifted by [lift] degrees. */
    private fun toes(toe: Number, lift: Number, floor: Number = 0): Limb {
        val a = lift.toFloat() * PI / 180
        return Limb(end = pt(toe.toFloat() - 11f * cos(a) + 3.4f * sin(a), floor.toFloat() + 2.6f + 11f * sin(a) + 3.4f * cos(a)), pitch = lift.toFloat())
    }
    /** A foot on its heel with the toes up. */
    private fun heel(x: Number, up: Number) = Limb(end = pt(x, Bones.ANKLE + up.toFloat() * 0.04f), pitch = -up.toFloat())
    private fun at(x: Number, y: Number, pitch: Number? = null) = Limb(end = pt(x, y), pitch = pitch?.toFloat())
    /** A limb at an angle from the shoulder or hip: 0 hangs down, 90 points forward, 180 up, −90 back. */
    private fun swing(angle: Number, reach: Number, pitch: Number? = null) = Limb(angle = angle.toFloat(), reach = reach.toFloat(), pitch = pitch?.toFloat())
    /** A limb with its knee or elbow pinned, for bones that point at the viewer. */
    private fun pinned(joint: Pt, end: Pt, pitch: Number? = null) = Limb(end = end, mid = joint, pitch = pitch?.toFloat())
    private fun both(l: Limb) = listOf(l, l)
    /** The hips of a torso leaning [torso] whose shoulder is at [shoulder]. */
    private fun hipFrom(shoulder: Pt, torso: Number) = shoulder - up(torso.toFloat()) * Bones.TORSO

    private fun side(muscles: Set<Muscle>, vararg keys: Key, props: List<Prop> = emptyList()) = Motion(View.SIDE, keys.toList(), muscles, props)
    private fun front(muscles: Set<Muscle>, vararg keys: Key, props: List<Prop> = emptyList()) = Motion(View.FRONT, keys.toList(), muscles, props)

    private val onHips = both(swing(-8, 35))
    private val straightArm = 47f

    // ---------- squats and lunges ----------

    private fun squat(arms1: List<Limb>, arms2: List<Limb>, lean: Number, props: List<Prop> = emptyList()) = side(
        setOf(QUADS, GLUTES),
        key(1.1, 0.4, Pose(pt(0, STAND), 3f, listOf(foot(1), foot(4)), arms1)),
        key(1.6, 0.4, Pose(pt(-22, 39), lean.toFloat(), listOf(foot(1), foot(4)), arms2, head = -12f)),
        props = props,
    )

    private fun reverseLunge(arms: List<Limb>, props: List<Prop> = emptyList()) = side(
        setOf(QUADS, GLUTES),
        key(0.6, 0.4, Pose(pt(1, STAND), 2f, listOf(foot(2), foot(1)), arms)),
        key(0.6, 0, Pose(pt(-8, 68), 5f, listOf(foot(2), at(-32, 17, 42)), arms)),
        key(0.8, 0.4, Pose(pt(-33, 44.5), 7f, listOf(foot(2), toes(-67, 62)), arms)),
        key(0.7, 0, Pose(pt(-8, 68), 6f, listOf(foot(2), at(-32, 17, 42)), arms)),
        props = props,
    )

    private fun splitSquat() = side(
        setOf(QUADS, GLUTES),
        key(1.2, 0.3, Pose(pt(-3, 73), 5f, listOf(foot(16), at(-42, 27, 168)), onHips)),
        key(1.7, 0.4, Pose(pt(-9, 45), 14f, listOf(foot(16), at(-42, 27, 168)), onHips, head = -6f)),
        props = listOf(Prop.Step(-68f, -36f, 23f)),
    )

    private fun stepUp() = side(
        setOf(QUADS, GLUTES),
        key(1.2, 0.4, Pose(pt(-6, 78), 10f, listOf(foot(24, 20), foot(-10)), listOf(swing(-14, 45), swing(24, 43)))),
        key(0.7, 0, Pose(pt(10, 84), 15f, listOf(foot(24, 20), at(0, 24, 34)), listOf(swing(4, 45), swing(6, 43)))),
        key(0.7, 0.5, Pose(pt(24, 99.3), 2f, listOf(foot(24, 20), swing(38, 52, 14)), listOf(swing(30, 42), swing(-22, 45)))),
        key(0.8, 0, Pose(pt(10, 84), 15f, listOf(foot(24, 20), at(0, 24, 34)), listOf(swing(4, 45), swing(6, 43)))),
        props = listOf(Prop.Step(10f, 62f, 20f)),
    )

    private val clasped = listOf(swing(-34, 20), swing(34, 20))

    private fun lateralLunge() = front(
        setOf(QUADS, ADDUCTORS, HIP_SIDE),
        key(0.6, 0.4, Pose(pt(-28, STAND), 0f, listOf(foot(-20), foot(-36)), clasped)),
        key(0.6, 0, Pose(pt(-4, 69), 4f, listOf(at(22, 13), foot(-36)), clasped)),
        key(0.7, 0.4, Pose(pt(24, 48), 9f, listOf(foot(46), foot(-36)), clasped)),
        key(0.7, 0, Pose(pt(-4, 69), 4f, listOf(at(22, 13), foot(-36)), clasped)),
    )

    private fun wallSit() = side(
        setOf(QUADS, GLUTES),
        key(1.6, 0.3, Pose(pt(0, 43), 0f, listOf(foot(36), foot(39)), both(at(20, 51)))),
        key(1.6, 0.3, Pose(pt(0, 43), 0f, listOf(foot(36), foot(39)), both(at(20, 51.8)), arch = 1.4f, head = -3f)),
        props = listOf(Prop.Wall(-10f, 118f, left = true)),
    )

    // ---------- hips and hamstrings ----------

    private fun singleLegDeadlift() = side(
        setOf(HAMSTRINGS, GLUTES),
        key(1.5, 0.4, Pose(pt(1, STAND), 3f, listOf(foot(1), swing(-8, 69)), both(swing(4, straightArm)))),
        key(1.8, 0.5, Pose(pt(-9, 75), 80f, listOf(foot(1), swing(-86, 73)), both(swing(0, straightArm)), head = -12f)),
    )

    private fun hinge(props: List<Prop>, muscles: Set<Muscle> = setOf(HAMSTRINGS, GLUTES)) = side(
        muscles,
        key(1.2, 0.4, Pose(pt(1, STAND), 2f, listOf(foot(1), foot(4)), both(swing(9, 46)))),
        key(1.7, 0.4, Pose(pt(-20, 70), 68f, listOf(foot(1), foot(4)), both(swing(-18, 46)), head = -14f)),
        props = props,
    )

    private fun swingBell() = side(
        setOf(GLUTES, HAMSTRINGS, CORE),
        key(0.75, 0.05, Pose(pt(-17, 66), 58f, listOf(foot(1), foot(4)), both(swing(-34, straightArm)), head = -16f)),
        key(0.55, 0.12, Pose(pt(2, STAND), -3f, listOf(foot(1), foot(4)), both(swing(86, straightArm)))),
        props = listOf(Prop.Kettlebell),
    )

    private val flatBack = pt(-44, 9)
    private val armsOnFloor = both(at(2.6, 4))

    private fun bridge(props: List<Prop> = emptyList()) = side(
        setOf(GLUTES, HAMSTRINGS),
        key(1.3, 0.3, Pose(hipFrom(flatBack, -91), -91f, listOf(foot(29), foot(32)), armsOnFloor)),
        key(1.1, 0.8, Pose(hipFrom(flatBack, -120), -120f, listOf(foot(29), foot(32)), armsOnFloor, head = 30f)),
        props = props,
    )

    private fun singleLegBridge() = side(
        setOf(GLUTES, HAMSTRINGS),
        key(1.3, 0.3, Pose(hipFrom(flatBack, -91), -91f, listOf(foot(29), swing(140, 72)), armsOnFloor)),
        key(1.1, 0.8, Pose(hipFrom(flatBack, -120), -120f, listOf(foot(29), swing(118, 72)), armsOnFloor, head = 30f)),
    )

    // Lying on the side, seen from the front: the thighs point at the viewer, so they look short.
    private fun clamshell(props: List<Prop> = emptyList()): Motion {
        val arms = listOf(at(83, 6), pinned(pt(23, 27), pt(31, 8)))
        fun pose(knee: Pt) = Pose(pt(-4, 14), 84.8f, listOf(pinned(pt(-31, 7), pt(-58, 6)), pinned(knee, pt(-58, 14))), arms)
        return front(setOf(HIP_SIDE, GLUTES), key(1.1, 0.3, pose(pt(-32, 19))), key(1.0, 0.6, pose(pt(-26, 45))), props = props)
    }

    private fun sideLegRaise(): Motion {
        val arms = listOf(at(83, 6), pinned(pt(23, 27), pt(31, 8)))
        fun pose(a: Number) = Pose(pt(-4, 14), 84.8f, listOf(swing(-90.5, 73), swing(a, 73)), arms)
        return front(setOf(HIP_SIDE), key(1.4, 0.3, pose(-92)), key(1.0, 0.6, pose(-124)))
    }

    private fun bandWalk(): Motion {
        fun pose(hip: Number, right: Limb, left: Limb) = Pose(pt(hip, 71), 0f, listOf(right.copy(splay = 0.45f), left.copy(splay = 0.45f)), clasped)
        return front(
            setOf(HIP_SIDE),
            key(0.35, 0.25, pose(-16, foot(-4), foot(-28))),
            key(0.35, 0, pose(-8, at(12, 11), foot(-28))),
            key(0.35, 0.25, pose(2, foot(28), foot(-28))),
            key(0.35, 0, pose(10, foot(28), at(-12, 11))),
            key(0.35, 0.25, pose(16, foot(28), foot(4))),
            key(0.35, 0, pose(8, foot(28), at(-12, 11))),
            key(0.35, 0.25, pose(-2, foot(28), foot(-28))),
            key(0.35, 0, pose(-10, at(12, 11), foot(-28))),
            props = listOf(Prop.MiniBand),
        )
    }

    // ---------- calves and shins ----------

    private fun calfRaise(floor: Number, low: Number, props: List<Prop>): Motion {
        val f = floor.toFloat()
        val hand = both(at(props.filterIsInstance<Prop.Wall>().first().x - 4f, 110 + f))
        return side(
            setOf(CALVES),
            key(1.5, 0.3, Pose(pt(1, STAND + f - (if (low.toFloat() < 0) 3 else 0)), 2f, listOf(toes(11, low, floor), swing(-22, 60)), hand)),
            key(0.9, 0.7, Pose(pt(5, STAND + f + 6.4f), 2f, listOf(toes(11, 38, floor), swing(-22, 60)), hand)),
            props = props,
        )
    }

    private fun soleusRaise() = side(
        setOf(CALVES),
        key(1.4, 0.3, Pose(pt(-10, 66), 8f, listOf(toes(11, 0), toes(14, 0)), both(at(27, 95)))),
        key(0.9, 0.7, Pose(pt(-7, 72), 8f, listOf(toes(11, 34), toes(14, 34)), both(at(27, 95)))),
        props = listOf(Prop.Wall(31f)),
    )

    private fun tibialisRaise() = side(
        setOf(SHINS),
        key(1.2, 0.3, Pose(pt(-12, 71.5), 0f, listOf(heel(18.5, 0), heel(20, 0)), both(swing(-2, 46)))),
        key(0.8, 0.6, Pose(pt(-12, 71.5), 0f, listOf(heel(18.5, 34), heel(20, 34)), both(swing(-2, 46)))),
        props = listOf(Prop.Wall(-22f, left = true)),
    )

    // ---------- core and upper body ----------

    private fun plank() = side(
        setOf(CORE, SHOULDERS),
        key(1.7, 0.3, Pose(pt(-3.5, 23.6), 81.6f, listOf(toes(-75.5, 76), toes(-75.2, 76)), both(at(63, 4.2)))),
        key(1.7, 0.3, Pose(pt(-3.5, 25), 82.6f, listOf(toes(-75.5, 76), toes(-75.2, 76)), both(at(63, 4.2)), arch = 1.6f)),
    )

    private fun sidePlank(): Motion {
        fun pose(hip: Pt, torso: Number, legs: Number) = Pose(
            hip, torso.toFloat(), listOf(swing(legs, 73), swing(legs.toFloat() - 3f, 73)),
            listOf(pinned(pt(45, 5), pt(55, 4)), swing(178, straightArm)),
        )
        return front(setOf(OBLIQUES, HIP_SIDE), key(1.2, 1.2, pose(pt(-0.7, 32), 76, -75.5)), key(1.2, 0.2, pose(pt(1, 20.5), 60, -87)))
    }

    private fun deadBug(): Motion {
        val bent = swing(135, 52.3)
        val long = swing(98, 72)
        val up = swing(180, straightArm)
        val back = swing(262, straightArm)
        fun pose(l1: Limb, l2: Limb, a1: Limb, a2: Limb) = Pose(pt(0, 9), -91f, listOf(l1, l2), listOf(a1, a2))
        return side(
            setOf(CORE),
            key(1.1, 0.25, pose(bent, bent, up, up)), key(1.3, 0.4, pose(long, bent, up, back)),
            key(1.1, 0.25, pose(bent, bent, up, up)), key(1.3, 0.4, pose(bent, long, back, up)),
        )
    }

    private fun hollowHold() = side(
        setOf(CORE, HIP_FLEXORS),
        key(1.2, 0.3, Pose(pt(0, 9), -90f, listOf(swing(94, 73), swing(94, 73)), both(swing(264, straightArm)))),
        key(1.2, 1.8, Pose(pt(0, 9), -70f, listOf(swing(107, 73), swing(107, 73)), both(swing(246, straightArm)), arch = 3f, head = 14f)),
    )

    private val kneeling = at(-37, 5, 174)
    private val allFours = 82.2f

    private fun birdDog(): Motion {
        val hand = at(45, 3)
        val reach = swing(94, straightArm)
        val kick = swing(-93, 73)
        fun pose(l1: Limb, l2: Limb, a1: Limb, a2: Limb) = Pose(pt(0, 41), allFours, listOf(l1, l2), listOf(a1, a2))
        return side(
            setOf(CORE, GLUTES, LOWER_BACK),
            key(1.0, 0.25, pose(kneeling, kneeling, hand, hand)), key(1.2, 0.8, pose(kick, kneeling, hand, reach)),
            key(1.0, 0.25, pose(kneeling, kneeling, hand, hand)), key(1.2, 0.8, pose(kneeling, kick, reach, hand)),
        )
    }

    private fun pushUp(): Motion {
        val legs = listOf(toes(-72, 76), toes(-71.7, 76))
        val hands = both(at(43, 3))
        return side(
            setOf(CHEST, ARMS, SHOULDERS),
            key(1.0, 0.3, Pose(pt(-2, 36.3), 72.8f, legs, hands)),
            key(1.4, 0.25, Pose(pt(1, 15.6), 89.2f, legs, hands, head = -8f)),
        )
    }

    private fun bandRow() = side(
        setOf(UPPER_BACK, ARMS),
        key(1.4, 0.3, Pose(pt(-20, 9.5), 10f, listOf(swing(93, 72), swing(92, 72)), both(swing(72, 46)))),
        key(1.0, 0.6, Pose(pt(-20, 9.5), -5f, listOf(swing(93, 72), swing(92, 72)), both(swing(28, 25)))),
        props = listOf(Prop.LongBand(aroundSole = true)),
    )

    private fun dumbbellRow() = side(
        setOf(UPPER_BACK, ARMS),
        key(1.4, 0.3, Pose(pt(-18, 68), 66f, listOf(foot(-20), foot(12)), listOf(swing(4, 46), at(14, 47)), head = -12f)),
        key(1.0, 0.5, Pose(pt(-18, 68), 64f, listOf(foot(-20), foot(12)), listOf(swing(-42, 24), at(14, 47)), head = -12f)),
        props = listOf(Prop.Dumbbell(both = false)),
    )

    // ---------- mobility ----------

    private fun catCow(): Motion {
        fun pose(arch: Number, head: Number) = Pose(pt(0, 41), allFours, both(kneeling), both(at(45, 3)), arch = arch.toFloat(), head = head.toFloat())
        return side(setOf(LOWER_BACK, UPPER_BACK), key(1.6, 0.6, pose(-7, -26)), key(1.6, 0.6, pose(10, 26)))
    }

    private fun thoracicRotation(): Motion {
        fun pose(elbow: Pt, hand: Pt, head: Number) = Pose(pt(0, 41), allFours, both(kneeling), listOf(pinned(elbow, hand), at(45, 3)), head = head.toFloat())
        return side(
            setOf(UPPER_BACK, OBLIQUES),
            key(0.9, 0.5, pose(pt(43, 24), pt(36, 4), 10)), key(0.8, 0, pose(pt(50, 42), pt(57, 50), -6)),
            key(0.9, 0.9, pose(pt(44, 71), pt(44, 94), -22)), key(0.8, 0, pose(pt(50, 42), pt(57, 50), -6)),
        )
    }

    private fun cobra() = side(
        setOf(CORE, HIP_FLEXORS),
        key(1.6, 0.4, Pose(pt(0, 9), 88f, both(at(-72, 5, 172)), both(at(35, 3)))),
        key(1.8, 1.4, Pose(pt(0, 9), 50f, both(at(-72, 5, 172)), both(at(35, 3)), arch = -5f, head = -14f)),
    )

    private fun childPose(): Motion {
        // The knee stays where it kneels while the hips travel around it.
        val shin = both(pinned(pt(0, 4), pt(-37, 5), 174))
        val hands = both(at(54, 3).copy(splay = 0.5f))
        return side(
            setOf(LOWER_BACK, UPPER_BACK, GLUTES),
            key(1.8, 0.4, Pose(pt(0, 41), allFours, shin, hands)),
            key(2.0, 1.6, Pose(pt(-33, 22), 102f, shin, hands, arch = 4f, head = -18f)),
        )
    }

    private fun hipFlexorStretch(): Motion {
        fun pose(x: Number, y: Number, torso: Number) = Pose(pt(x, y), torso.toFloat(), listOf(at(-47, 5, 174), foot(34)), onHips)
        return side(setOf(HIP_FLEXORS, QUADS), key(1.6, 0.4, pose(-5, 43, 3)), key(1.8, 1.6, pose(9, 40.5, -5)))
    }

    private fun worldsGreatest(): Motion {
        fun pose(arm: Limb, head: Number) = Pose(pt(-4, 34), 66f, listOf(foot(38), toes(-73, 70)), listOf(arm, at(34, 4)), head = head.toFloat())
        return side(
            setOf(HIP_FLEXORS, HAMSTRINGS, UPPER_BACK),
            key(1.3, 0.5, pose(at(46, 6), 0)), key(1.5, 1.0, pose(swing(182, straightArm), -24)),
        )
    }

    private fun hamstringStretch(): Motion {
        fun pose(hip: Pt, torso: Number, hand: Pt) = Pose(hip, torso.toFloat(), listOf(heel(34, 28), foot(-5)), listOf(at(hand.x, hand.y), at(hand.x, hand.y)))
        return side(setOf(HAMSTRINGS, CALVES), key(1.6, 0.4, pose(pt(-8, 65), 12, pt(9, 62))), key(1.8, 1.6, pose(pt(-11, 64), 54, pt(20, 45))))
    }

    private fun bandHamstring() = side(
        setOf(HAMSTRINGS, CALVES),
        key(1.7, 0.3, Pose(pt(0, 9), -91f, listOf(swing(122, 72), at(72, 6)), both(swing(128, 36)))),
        key(1.8, 1.5, Pose(pt(0, 9), -91f, listOf(swing(172, 73), at(72, 6)), both(swing(142, 28)))),
        props = listOf(Prop.LongBand(aroundSole = true)),
    )

    private fun downwardDog(): Motion {
        val hands = both(at(59, 3))
        val flat = foot(-38)
        val lifted = toes(-27, 40)
        return side(
            setOf(CALVES, HAMSTRINGS),
            key(0.9, 0.7, Pose(pt(-5, 66.5), 134f, listOf(flat, lifted), hands)),
            key(0.9, 0.7, Pose(pt(-5, 66.5), 134f, listOf(lifted, flat), hands)),
        )
    }

    private fun legSwings() = side(
        setOf(HIP_FLEXORS, HAMSTRINGS),
        key(0.8, 0.05, Pose(pt(1, STAND), 8f, listOf(swing(-34, 71), foot(1)), listOf(at(33, 112), at(33, 112)))),
        key(0.8, 0.05, Pose(pt(1, STAND), -3f, listOf(swing(56, 73), foot(1)), listOf(at(33, 112), at(33, 112)))),
        props = listOf(Prop.Wall(36f)),
    )

    private fun calfStretch() = side(
        setOf(CALVES),
        key(1.5, 0.4, Pose(pt(-6, 69), 10f, listOf(foot(-38), foot(8)), both(at(41, 102)))),
        key(1.7, 1.6, Pose(pt(1, 66), 15f, listOf(foot(-38), foot(8)), both(at(41, 102)))),
        props = listOf(Prop.Wall(44f)),
    )

    private fun ankleRocks() = side(
        setOf(CALVES, SHINS),
        key(1.1, 0.3, Pose(pt(-9, 42), 2f, listOf(foot(28), at(-46, 5, 174)), onHips)),
        key(1.1, 0.6, Pose(pt(9, 41), 10f, listOf(foot(28), at(-46, 5, 174)), onHips)),
        props = listOf(Prop.Wall(53f, 120f)),
    )

    private fun figureFour() = side(
        setOf(GLUTES, HIP_SIDE),
        key(1.6, 0.4, Pose(pt(0, 9), -91f, listOf(pinned(pt(22, 35), pt(6, 47)), swing(136, 54)), listOf(at(0, 24), at(0, 24)))),
        key(1.8, 1.6, Pose(pt(0, 9), -93f, listOf(pinned(pt(13, 39), pt(-6, 45)), swing(150, 46)), listOf(at(-6, 32), at(-6, 32)), head = 6f)),
    )

    private fun deepSquat(): Motion {
        fun pose(x: Number) = x.toFloat().let { s ->
            Pose(pt(s, 25), 0f, listOf(pinned(pt(31 + s * 0.6f, 40), pt(23, 6)), pinned(pt(-31 + s * 0.6f, 40), pt(-23, 6))),
                listOf(pinned(pt(21 + s * 0.8f, 44), pt(2 + s, 54)), pinned(pt(-21 + s * 0.8f, 44), pt(-2 + s, 54))))
        }
        return front(setOf(ADDUCTORS, HIP_SIDE), key(1.3, 0.5, pose(-7)), key(1.3, 0.5, pose(7)))
    }

    private fun quadStretch() = side(
        setOf(QUADS, HIP_FLEXORS),
        key(1.2, 0.4, Pose(pt(0, STAND), 2f, listOf(at(-24, 22, 62), foot(1)), listOf(swing(-14, 45), at(31, 112)))),
        key(1.4, 2.2, Pose(pt(3, STAND), -2f, listOf(at(-13, 79, 196), foot(1)), listOf(at(-15, 80), at(31, 112)))),
        props = listOf(Prop.Wall(34f)),
    )

    private fun rollerBack(): Motion {
        fun pose(x: Number, roller: Number) = x.toFloat().let { s ->
            Pose(pt(s, 16), -103f + 26f, both(foot(38)), both(swing(236, 22)), head = -4f, prop = pt(roller, Prop.Roller.R))
        }
        return side(setOf(UPPER_BACK), key(1.5, 0.3, pose(-2, -33)), key(1.5, 0.3, pose(12, -26)), props = listOf(Prop.Roller))
    }

    private fun rollerCalf(): Motion {
        fun pose(s: Float) = Pose(pt(-30 + s, 14), -34.5f - s * 0.5f, listOf(at(41 + s, 20), pinned(pt(8 + s, 36), pt(37 + s, 29))), both(at(-64, 4)), head = 16f, prop = pt(20 + s / 2, Prop.Roller.R))
        return side(setOf(CALVES), key(1.4, 0.3, pose(-5f)), key(1.4, 0.3, pose(7f)), props = listOf(Prop.Roller))
    }

    private fun rollerQuads(): Motion {
        fun pose(s: Float) = Pose(pt(-3 + s, 24), 82f, both(at(-75 + s, 22, 120)), both(at(62, 4.2)), head = -8f, prop = pt(-21 + s / 2, Prop.Roller.R))
        return side(setOf(QUADS), key(1.5, 0.3, pose(-7f)), key(1.5, 0.3, pose(7f)), props = listOf(Prop.Roller))
    }

    private val armsDown = both(swing(4, straightArm))

    private val atChest = both(swing(40, 21))
    private val oneDumbbell = listOf(Prop.Dumbbell(both = false, angle = 90f))

    /** The movements that look different with one weight instead of a pair. */
    private val withOneWeight: Map<String, () -> Motion> = mapOf(
        "weighted_lunge" to { reverseLunge(atChest, oneDumbbell) },
        "romanian_deadlift" to { hinge(oneDumbbell) },
    )

    private val all: Map<String, () -> Motion> = mapOf(
        "squat" to { squat(both(swing(12, 46)), both(swing(84, 46)), 36) },
        "goblet_squat" to { squat(both(swing(40, 21)), both(swing(44, 21)), 27, listOf(Prop.Dumbbell(both = false, angle = 90f))) },
        "wall_sit" to ::wallSit,
        "reverse_lunge" to { reverseLunge(onHips) },
        "weighted_lunge" to { reverseLunge(armsDown, listOf(Prop.Dumbbell())) },
        "split_squat" to ::splitSquat,
        "step_up" to ::stepUp,
        "lateral_lunge" to ::lateralLunge,
        "single_leg_deadlift" to ::singleLegDeadlift,
        "romanian_deadlift" to { hinge(listOf(Prop.Dumbbell())) },
        "band_deadlift" to { hinge(listOf(Prop.LongBand())) },
        "kettlebell_swing" to ::swingBell,
        "glute_bridge" to { bridge() },
        "band_bridge" to { bridge(listOf(Prop.MiniBand)) },
        "single_leg_bridge" to ::singleLegBridge,
        "clamshell" to { clamshell() },
        "band_clamshell" to { clamshell(listOf(Prop.MiniBand)) },
        "side_leg_raise" to ::sideLegRaise,
        "band_walk" to ::bandWalk,
        "calf_raise" to { calfRaise(0, 0, listOf(Prop.Wall(31f))) },
        "calf_raise_step" to { calfRaise(16, -16, listOf(Prop.Step(-1f, 36f, 16f), Prop.Wall(36f, 166f))) },
        "soleus_raise" to ::soleusRaise,
        "tibialis_raise" to ::tibialisRaise,
        "plank" to ::plank,
        "side_plank" to ::sidePlank,
        "dead_bug" to ::deadBug,
        "hollow_hold" to ::hollowHold,
        "bird_dog" to ::birdDog,
        "push_up" to ::pushUp,
        "band_row" to ::bandRow,
        "dumbbell_row" to ::dumbbellRow,
        "cat_cow" to ::catCow,
        "thoracic_rotation" to ::thoracicRotation,
        "cobra" to ::cobra,
        "child_pose" to ::childPose,
        "roller_back" to ::rollerBack,
        "hip_flexor_stretch" to ::hipFlexorStretch,
        "worlds_greatest_stretch" to ::worldsGreatest,
        "quad_stretch" to ::quadStretch,
        "roller_quads" to ::rollerQuads,
        "hamstring_stretch" to ::hamstringStretch,
        "band_hamstring_stretch" to ::bandHamstring,
        "downward_dog" to ::downwardDog,
        "leg_swings" to ::legSwings,
        "calf_stretch" to ::calfStretch,
        "ankle_rocks" to ::ankleRocks,
        "roller_calf" to ::rollerCalf,
        "figure_four" to ::figureFour,
        "deep_squat" to ::deepSquat,
    )
}
