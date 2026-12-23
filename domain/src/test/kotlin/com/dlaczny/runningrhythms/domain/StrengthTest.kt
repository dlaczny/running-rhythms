package com.dlaczny.runningrhythms.domain

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue

class StrengthTest {
    private val half = Race(id = "h1", name = null, date = "2027-04-18", distance = RaceDistance.HALF, priority = RacePriority.A)
    private val profile = Profile(
        name = "Test", level = Level.INTERMEDIATE, races = listOf(half), recentRace = RecentRace(10.0, 3000.0),
        currentWeeklyKm = 30.0, longestRecentRunKm = 12.0, runDays = listOf(1, 3, 5, 6), longRunDay = 6, startDate = "2027-01-11",
    )
    private fun ids(): () -> String { var n = 0; return { "s${n++}" } }
    private fun plan(p: Profile) = Generator.generatePlan(p, GenerateOptions(newId = ids()))

    @Test
    fun offByDefaultAndLeavesTheRunsAlone() {
        val base = plan(profile)
        assertNull(base.supportSessions)
        val with = plan(profile.copy(support = SupportSettings()))
        assertEquals(base.workouts.map { it.id to it.date }, with.workouts.map { it.id to it.date })
        assertTrue(with.supportSessions!!.isNotEmpty())
    }

    @Test
    fun twoSessionsPerWeekAvoidHardRunsAndRaces() {
        val p = plan(profile.copy(support = SupportSettings()))
        val byDate = p.workouts.associateBy { it.date }
        val hard = setOf(WorkoutType.TEMPO, WorkoutType.INTERVALS, WorkoutType.HILLS, WorkoutType.LONG, WorkoutType.RACE)
        val strength = p.supportSessions!!.filter { it.kind == SupportKind.STRENGTH }
        assertTrue(strength.size >= 10)
        for (s in strength) {
            assertTrue(byDate[s.date]?.type !in hard, "strength on a hard day ${s.date}")
            assertTrue(byDate[Dates.addDays(s.date, 1)]?.type !in hard, "strength before a hard day ${s.date}")
        }
        val perWeek = p.supportSessions!!.groupBy { Dates.mondayOf(it.date) }
        assertTrue(perWeek.values.all { it.size <= 2 })
        assertTrue(p.supportSessions!!.none { it.date == half.date })
        assertTrue(p.supportSessions!!.all { it.exercises.size in 3..8 })
    }

    @Test
    fun polishTextsAndNoSessionsWhenZero() {
        val pl = Generator.generatePlan(profile.copy(support = SupportSettings()), GenerateOptions(newId = ids(), lang = Lang.PL))
        assertTrue(pl.supportSessions!!.any { it.title.startsWith("Siła") })
        val none = plan(profile.copy(support = SupportSettings(strengthPerWeek = 0, mobilityPerWeek = 0)))
        assertEquals(emptyList<SupportSession>(), none.supportSessions)
    }

    @Test
    fun replanKeepsPastDoneAndManualSessions() {
        val old = plan(profile.copy(support = SupportSettings()))
        val sessions = old.supportSessions!!
        val past = sessions.first()
        val manual = sessions.last().copy(manual = true)
        val oldEdited = old.copy(supportSessions = sessions.dropLast(1) + manual)
        val resume = Dates.addDays(past.date, 14)
        val gen = Generator.generatePlan(profile.copy(support = SupportSettings(strengthPerWeek = 2, mobilityPerWeek = 0)), GenerateOptions(newId = ids(), resumeFrom = resume))
        val merged = Strength.merge(oldEdited, gen.supportSessions, resume)!!
        assertTrue(merged.any { it.id == past.id })
        assertTrue(merged.any { it.id == manual.id })
        assertTrue(merged.filter { it.date >= resume && !it.manual }.all { it.kind == SupportKind.STRENGTH })
    }
}
