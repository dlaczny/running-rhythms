package com.dlaczny.runningrhythms.domain

import kotlin.math.abs
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/** The training rules of the generator, checked over many runners: distance, level, days, starting volume and time to the race. */
class PlanStandardsTest {
    private data class Case(val name: String, val plan: Plan)

    private val recent = RecentRace(10.0, 3000.0)
    private val dayChoices = mapOf(3 to listOf(1, 3, 6), 4 to listOf(1, 3, 4, 6), 5 to listOf(0, 1, 3, 5, 6), 7 to listOf(0, 1, 2, 3, 4, 5, 6))

    private fun profile(races: List<Race>, km: Double, longest: Double, days: Int, level: Level, start: IsoDate = "2027-01-04") = Profile(
        name = "", races = races, recentRace = recent, currentWeeklyKm = km, longestRecentRunKm = longest,
        runDays = dayChoices.getValue(days), longRunDay = 6, level = level, startDate = start, paceState = PaceStates.fromRecentRace(recent),
    )

    private val cases: List<Case> = buildList {
        for (d in RaceDistance.entries) for (level in Level.entries) for (days in dayChoices.keys) for (weeks in listOf(9, 14, 20, 30))
            for ((km, longest) in listOf(12.0 to 5.0, 20.0 to 8.0, 30.0 to 12.0, 50.0 to 18.0)) {
                val race = Race("r", null, Dates.addDays("2027-01-10", 7 * (weeks - 1)), d, priority = RacePriority.A)
                add(Case("$d $level ${days}d ${weeks}w ${km}km", Generator.generatePlan(profile(listOf(race), km, longest, days, level))))
            }
        val season = listOf(
            Race("a", null, "2027-04-18", RaceDistance.HALF, priority = RacePriority.B),
            Race("b", null, "2027-06-20", RaceDistance.HALF, priority = RacePriority.A),
            Race("c", null, "2027-10-17", RaceDistance.MARATHON, priority = RacePriority.A),
            Race("d", null, "2027-12-12", RaceDistance.TEN_K, priority = RacePriority.A),
        )
        for (level in Level.entries) for (days in dayChoices.keys) add(Case("season $level ${days}d", Generator.generatePlan(profile(season, 20.0, 8.0, days, level))))
    }

    private fun Plan.week(w: PlanWeek) = workouts.filter { Dates.mondayOf(it.date) == w.start }
    private fun Plan.normalWeeks() = weeks.filter { w -> week(w).none { it.type == WorkoutType.RACE } }

    private fun hardKm(steps: List<Step>, paces: Paces): Double = steps.sumOf { s ->
        when (s) {
            is RepeatStep -> hardKm(s.steps, paces) * s.times
            is SimpleStep -> if (s.kind == SimpleStepKind.RUN && s.zone != null && s.zone != PaceZone.EASY) Generator.measureSteps(listOf(s), paces).metres / 1000 else 0.0
        }
    }

    private fun isLong(w: Workout) = Dates.weekday(w.date) == 6 && w.type != WorkoutType.RACE
    private fun isHard(w: Workout, paces: Paces) = if (isLong(w)) hardKm(w.steps, paces) > 0 else w.type != WorkoutType.EASY

    /** Runs [check] on every normal week and reports all the weeks that fail it. */
    private fun everyWeek(check: (Plan, PlanWeek, List<Workout>) -> String?) {
        val bad = cases.flatMap { c -> c.plan.normalWeeks().mapNotNull { w -> check(c.plan, w, c.plan.week(w))?.let { "${c.name}, week ${w.index} (${w.phase}): $it" } } }
        assertTrue(bad.isEmpty(), "${bad.size} weeks, first:\n" + bad.take(8).joinToString("\n"))
    }

    @Test
    fun `workouts add up to the week's target, never well past it`() = everyWeek { _, w, ws ->
        val sum = ws.sumOf { it.plannedKm }
        if (sum > w.targetKm * 1.08 + 1) "$sum km for a target of ${w.targetKm}" else null
    }

    @Test
    fun `most running is easy`() = everyWeek { p, w, ws ->
        val share = ws.filter { isHard(it, p.paces) }.sumOf { hardKm(it.steps, p.paces) } / w.targetKm
        val limit = if (w.phase == Phase.PEAK) 0.33 else 0.29
        if (share > limit) "${(share * 100).toInt()} % is faster than easy: ${ws.map { it.title }}" else null
    }

    @Test
    fun `at most two hard sessions, one for beginners, with the long run counted and an easy day between`() = everyWeek { p, _, ws ->
        val hard = ws.filter { isHard(it, p.paces) }
        val tooClose = ws.filter { isHard(it, p.paces) && !isLong(it) }.zipWithNext().any { (a, b) -> Dates.daysBetween(a.date, b.date) < 2 }
        if (hard.size > (if (p.profile.level == Level.BEGINNER) 1 else 2) || tooClose) "${hard.map { it.date + " " + it.title }}" else null
    }

    @Test
    fun `one contact with hills a week at most, none in lighter and taper weeks`() = everyWeek { _, w, ws ->
        val hills = ws.count { it.type == WorkoutType.HILLS || "hill sprints" in it.title }
        if (hills > (if (w.deload || w.phase == Phase.TAPER || w.phase == Phase.RECOVERY) 0 else 1)) "$hills hill sessions" else null
    }

    @Test
    fun `hills come back every few weeks after the base phase`() {
        val p = cases.first { it.name == "MARATHON INTERMEDIATE 4d 30w 30.0km" }.plan
        val later = p.weeks.filter { it.phase == Phase.BUILD || it.phase == Phase.PEAK }
        assertTrue(later.count { w -> p.week(w).any { "hill sprints" in it.title } } >= later.size / 5)
    }

    @Test
    fun `half and marathon plans have VO2max intervals in the build phase only`() {
        for (c in cases.filter { (it.name.startsWith("HALF") || it.name.startsWith("MARATHON")) && it.plan.profile.level != Level.BEGINNER }) {
            val with = c.plan.weeks.filter { w -> c.plan.week(w).any { "VO2max" in it.title } }
            assertTrue(with.all { it.phase == Phase.BUILD && !it.deload }, c.name)
            assertTrue(with.zipWithNext().all { (a, b) -> b.index - a.index >= 2 }, "${c.name}: weeks ${with.map { it.index }}")
            val build = c.plan.weeks.count { it.phase == Phase.BUILD && !it.deload }
            if (build >= 4 && c.plan.profile.currentWeeklyKm >= 20) assertTrue(with.isNotEmpty(), "${c.name}: none in $build build weeks")
        }
    }

    @Test
    fun `no training run is much longer than the longest one before it`() {
        for (c in cases.filter { !it.name.startsWith("season") }) {
            var longest = c.plan.profile.longestRecentRunKm
            for (w in c.plan.workouts.filter { it.type != WorkoutType.RACE }) {
                assertTrue(w.plannedKm <= maxOf(longest * 1.1, 5.5) + 0.3, "${c.name}: ${w.date} ${w.title} ${w.plannedKm} km after a longest run of $longest")
                longest = maxOf(longest, w.plannedKm)
            }
        }
    }

    @Test
    fun `the distance in a title is the distance of the run`() {
        val km = Regex("^([0-9.]+) ?km (?:long|easy|progression)")
        for (c in cases) for (w in c.plan.workouts) {
            val title = km.find(w.title)?.groupValues?.get(1)?.toDouble() ?: continue
            assertTrue(abs(title - w.plannedKm) <= 0.6, "${c.name}: \"${w.title}\" has steps for ${w.plannedKm} km")
        }
    }

    @Test
    fun `a marathon block has long runs of 27 to 30 km and marathon pace that grows`() {
        val p = Generator.generatePlan(profile(listOf(Race("m", null, "2027-05-23", RaceDistance.MARATHON, priority = RacePriority.A)), 32.0, 15.0, 4, Level.INTERMEDIATE))
        val long = p.workouts.filter { isLong(it) }.map { it.plannedKm }
        assertTrue(long.count { it in 26.9..30.1 } in 2..4, "$long")
        assertTrue(p.workouts.filter { isLong(it) }.all { it.estDurationSec <= 3 * 3600 + 60 })
        val pace = p.workouts.filter { "at marathon pace" in it.title }.map { hardKm(it.steps, p.paces) }
        val peak = p.weeks.last { it.phase == Phase.PEAK }.start
        assertTrue(pace.max() >= 8.0 && pace.first() < pace.max(), "$pace")
        assertTrue(p.workouts.filter { Dates.mondayOf(it.date) > peak && it.type != WorkoutType.RACE }.any { "at marathon pace" in it.title }, "some marathon pace in the taper")
    }

    @Test
    fun `after a race hard sessions wait and volume comes back in steps`() {
        val p = cases.first { it.name == "season INTERMEDIATE 4d" }.plan
        fun firstHardAfter(date: IsoDate) = p.workouts.first { it.date > date && isHard(it, p.paces) }.date
        assertTrue(Dates.daysBetween("2027-06-20", firstHardAfter("2027-06-20")) >= 10)
        assertTrue(Dates.daysBetween("2027-10-17", firstHardAfter("2027-10-17")) >= 21)
        assertTrue(p.workouts.none { it.date > "2027-10-17" && it.date < "2027-10-21" }, "rest right after the marathon")
        val back = p.weeks.filter { it.start > "2027-06-20" }.take(4).map { it.targetKm }
        assertTrue(back.zipWithNext().all { (a, b) -> b <= a * 1.35 }, "$back")
        // The week after the training half is light, with nothing hard in its first days.
        val after = p.week(p.weeks.first { it.start == "2027-04-19" })
        assertTrue(after.none { it.date < "2027-04-22" && isHard(it, p.paces) }, "${after.map { it.title }}")
    }

    @Test
    fun `the last three weeks before the taper are never lighter ones`() {
        for (c in cases.filter { !it.name.startsWith("season") }) {
            val loading = c.plan.weeks.filter { it.phase != Phase.TAPER }
            assertFalse(loading.takeLast(3).any { it.deload }, c.name)
        }
    }

    @Test
    fun `new plans record the rules they were made with`() {
        val p = cases.first().plan
        assertEquals(Generator.RULES, p.rules)
        assertFalse(p.hasOldRules)
        assertTrue(p.copy(rules = null).hasOldRules)
    }
}
