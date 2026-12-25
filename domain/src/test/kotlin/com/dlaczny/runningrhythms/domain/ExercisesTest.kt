package com.dlaczny.runningrhythms.domain

import com.dlaczny.runningrhythms.domain.motion.Bones
import com.dlaczny.runningrhythms.domain.motion.Capsule
import com.dlaczny.runningrhythms.domain.motion.Frame
import com.dlaczny.runningrhythms.domain.motion.Motion
import com.dlaczny.runningrhythms.domain.motion.Motions
import com.dlaczny.runningrhythms.domain.motion.Paint
import com.dlaczny.runningrhythms.domain.motion.View
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class ExercisesTest {
    private val none = SupportSettings()
    /** Every movement, and the versions for one weight. */
    private val motions = Motions.ids.map { it to Motions.of(it)!! } + listOf("weighted_lunge", "romanian_deadlift").map { "$it with one weight" to Motions.of(it, singleWeight = true)!! }
    private fun moments(m: Motion) = m.let { generateSequence(0f) { it + 0.05f }.takeWhile { it <= m.duration }.map { it to m } }

    @Test
    fun `every exercise has an animation and both languages`() {
        assertEquals(Exercises.all.map { it.id }.toSet(), Motions.ids)
        assertEquals(Exercises.all.size, Exercises.all.map { it.id }.toSet().size)
        for (e in Exercises.all) {
            assertNotNull(Motions.of(e.id), e.id)
            assertTrue(e.muscles.isNotEmpty(), e.id)
            assertTrue((e.reps == null) != (e.seconds == null), e.id)
            for (l in Lang.entries) { assertTrue(e.name(l).isNotBlank()); assertEquals(3, e.cues(l).size, e.id) }
            e.replaces?.let { r -> assertEquals(e.slot, Exercises.find(r)?.slot, e.id) }
        }
    }

    @Test
    fun `limbs always reach their targets`() {
        for ((id, m) in motions) for ((t, _) in moments(m)) assertTrue(m.joints(t).miss < 0.6f, "$id at $t: ${m.joints(t).miss}")
    }

    @Test
    fun `nothing jumps, not even where the loop closes`() {
        for ((id, m) in motions) {
            var t = 0f
            while (t < m.duration + 0.2f) {
                val a = m.joints(t); val b = m.joints(t + 0.02f)
                for ((p, q) in (a.knees + a.ankles + a.elbows + a.hands + a.headAt).zip(b.knees + b.ankles + b.elbows + b.hands + b.headAt)) assertTrue((p - q).length < 8f, "$id at $t")
                t += 0.02f
            }
        }
    }

    @Test
    fun `the body stays above the floor`() {
        for ((id, m) in motions) for ((t, _) in moments(m)) {
            val j = m.joints(t)
            assertTrue(j.headAt.y > Bones.HEAD - 3f, "$id head at $t: ${j.headAt.y}")
            for (p in j.knees + j.ankles + j.elbows + j.hands) assertTrue(p.y > 1.5f, "$id at $t: ${p.y}")
        }
    }

    @Test
    fun `the picture fits its frame`() {
        for ((id, m) in motions) {
            val f = Frame(m)
            for ((t, _) in moments(m)) for (s in m.shapes(t).filterIsInstance<Capsule>().filter { it.paint != Paint.HALO }) for ((p, r) in listOf(s.a to s.ra, s.b to s.rb)) {
                assertTrue(f.x(p) - r * f.scale >= 2f && f.x(p) + r * f.scale <= Frame.WIDTH - 2f, "$id x at $t")
                assertTrue(f.y(p) - r * f.scale >= 2f && f.y(p) + r * f.scale <= Frame.HEIGHT - 2f, "$id y at $t")
            }
        }
        assertTrue(Motions.ids.any { Motions.of(it)!!.view == View.FRONT })
    }

    @Test
    fun `without equipment everything is bodyweight`() {
        for (kind in SupportKind.entries) for (n in 0..11) for (e in Strength.exercises(kind, n, none, Lang.EN)) assertTrue(e.def!!.needs.isEmpty(), e.id)
    }

    @Test
    fun `each piece of equipment gets used and only that one`() {
        for (q in Equipment.entries) {
            val s = SupportSettings(minutes = 30, equipment = listOf(q))
            val planned = SupportKind.entries.flatMap { k -> (0..11).flatMap { Strength.exercises(k, it, s, Lang.EN) } }.map { it.def!! }
            assertTrue(planned.any { q in it.needs }, q.key)
            assertTrue(planned.all { it.fits(listOf(q)) }, q.key)
        }
        val band = Exercises.rotation(Slot.GLUTES, listOf(Equipment.MINI_BAND)).map { it.id }
        assertTrue("band_bridge" in band && "glute_bridge" !in band)
    }

    @Test
    fun `sessions fill their time without repeating an exercise`() {
        for (kind in SupportKind.entries) for (minutes in listOf(10, 20, 30, 45)) for (n in 0..7) for (gear in listOf(emptyList(), Equipment.entries)) {
            val list = Strength.exercises(kind, n, SupportSettings(minutes = minutes, equipment = gear), Lang.PL)
            assertEquals(list.size, list.map { it.id }.toSet().size)
            assertTrue(list.size >= 3)
            val total = list.sumOf { it.def!!.estimate() } / 60.0
            if (minutes in 20..30) assertTrue(total in minutes * 0.75..minutes * 1.2, "$kind $n $minutes: $total")
        }
        val light = Strength.exercises(SupportKind.STRENGTH, 0, none, Lang.EN, light = true)
        assertTrue(light.first().detail.startsWith("2 × "))
    }

    @Test
    fun `alternatives fit the equipment and leave out the exercise itself`() {
        for (e in Exercises.all) {
            val alt = Exercises.alternatives(e.id, emptyList())
            assertTrue(alt.isNotEmpty() && alt.none { it.id == e.id || it.needs.isNotEmpty() || it.kind != e.kind }, e.id)
        }
    }

    @Test
    fun `one weight changes the instructions of exercises made for a pair`() {
        for (e in Exercises.all) for (l in Lang.entries) {
            val differs = e.cues(l, singleWeight = true) != e.cues(l)
            assertEquals(e.id in setOf("weighted_lunge", "romanian_deadlift"), differs, e.id)
            assertEquals(3, e.cues(l, singleWeight = true).size)
        }
    }

    @Test
    fun `the change log names what changed`() {
        val s = SupportSession("s1", "2027-01-05", SupportKind.STRENGTH, "Strength A", 20, listOf(Exercise("Plank", "3 × 40 s", "plank")))
        val p = Profile("T", emptyList(), RecentRace(10.0, 3000.0), 30.0, 12.0, listOf(1, 3), null, 3, Level.INTERMEDIATE, "2027-01-04", support = SupportSettings())
        val plan = Plan("x", p, PaceMath.pacesFromVdot(45.0), emptyList(), emptyList(), supportSessions = listOf(s))
        val gear = plan.copy(profile = p.copy(support = SupportSettings(equipment = listOf(Equipment.MINI_BAND))))
        assertTrue(PlanDiff.lines(Snapshot(plan), Snapshot(gear)).single().contains("Mini band"))
        val one = plan.copy(profile = p.copy(support = SupportSettings(singleWeight = true)))
        assertTrue(PlanDiff.lines(Snapshot(plan), Snapshot(one)).single().contains("one weight"))
        assertTrue(PlanDiff.lines(Snapshot(plan), Snapshot(plan.copy(supportSessions = listOf(s.copy(done = true))))).single().endsWith("done"))
    }
}
