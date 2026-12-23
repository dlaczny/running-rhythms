package com.dlaczny.runningrhythms.domain

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue

/** The generator and the alternatives speak English by default and Polish on request, with the same plan either way. */
class GeneratorLangTest {
    private val polish = Regex("[ąćęłńóśźżĄĆĘŁŃÓŚŹŻ]")
    private val half = Race(id = "h1", name = null, date = "2027-04-18", distance = RaceDistance.HALF, priority = RacePriority.A)
    private val tuneUp = Race(id = "t1", name = null, date = "2027-02-14", distance = RaceDistance.TEN_K, priority = RacePriority.B)
    private val profile = Profile(
        name = "Test",
        level = Level.INTERMEDIATE,
        races = listOf(tuneUp, half),
        recentRace = RecentRace(10.0, 3000.0),
        currentWeeklyKm = 30.0,
        longestRecentRunKm = 12.0,
        runDays = listOf(0, 1, 3, 5, 6),
        longRunDay = 6,
        startDate = "2027-01-04",
    )

    private fun ids(): () -> String { var n = 0; return { "w${n++}" } }
    private val en = Generator.generatePlan(profile, GenerateOptions(newId = ids()))
    private val pl = Generator.generatePlan(profile, GenerateOptions(newId = ids(), lang = Lang.PL))

    private fun texts(w: Workout): List<String> {
        fun notes(steps: List<Step>): List<String> = steps.flatMap {
            when (it) {
                is SimpleStep -> listOfNotNull(it.note)
                is RepeatStep -> notes(it.steps)
            }
        }
        return listOf(w.title, w.description) + notes(w.steps)
    }

    @Test
    fun `English is the default and has no Polish text`() {
        assertEquals(en.workouts, Generator.generatePlan(profile, GenerateOptions(newId = ids(), lang = Lang.EN)).workouts)
        for (w in en.workouts) {
            assertTrue(w.title.isNotBlank() && w.description.isNotBlank(), w.date)
            for (t in texts(w)) assertFalse(polish.containsMatchIn(t), "$t (${w.title})")
        }
        assertTrue(en.workouts.any { it.title.startsWith("Race day: Half marathon") })
        assertTrue(en.workouts.any { it.title.startsWith("Tune-up race: 10K") })
    }

    @Test
    fun `Polish plan keeps the Polish text`() {
        assertTrue(pl.workouts.any { it.title.startsWith("Dzień startu: Półmaraton") })
        assertTrue(pl.workouts.any { texts(it).any { t -> polish.containsMatchIn(t) } })
    }

    @Test
    fun `both languages give the same plan apart from text`() {
        assertEquals(en.weeks, pl.weeks)
        assertEquals(en.paces, pl.paces)
        assertEquals(en.workouts.size, pl.workouts.size)
        for ((a, b) in en.workouts.zip(pl.workouts)) {
            assertEquals(a.date, b.date)
            assertEquals(a.type, b.type)
            assertEquals(a.plannedKm, b.plannedKm)
            assertEquals(a.estDurationSec, b.estDurationSec)
            assertEquals(a.steps.size, b.steps.size)
        }
    }

    @Test
    fun `validation errors follow the language`() {
        val bad = profile.copy(runDays = listOf(1, 3))
        assertEquals("Choose 3 to 7 running days per week.", assertThrows<PlanInputException> { Generator.generatePlan(bad) }.message)
        assertEquals(
            "Wybierz od 3 do 7 dni biegowych w tygodniu.",
            assertThrows<PlanInputException> { Generator.generatePlan(bad, GenerateOptions(lang = Lang.PL)) }.message,
        )
    }

    @Test
    fun `race titles follow the language`() {
        assertEquals("Half marathon", Generator.raceTitle(half))
        assertEquals("Półmaraton", Generator.raceTitle(half, Lang.PL))
        assertEquals("Mój start", Generator.raceTitle(half.copy(name = " Mój start "), Lang.EN))
    }

    @Test
    fun `alternatives follow the language`() {
        val tempo = en.workouts.first { it.type == WorkoutType.TEMPO || it.type == WorkoutType.INTERVALS }
        val enAlts = Alternatives.options(tempo, en.paces, profile.longRunDay).alternatives
        val plAlts = Alternatives.options(tempo, en.paces, profile.longRunDay, Lang.PL).alternatives
        assertTrue(enAlts.isNotEmpty())
        assertEquals(enAlts.map { it.id }, plAlts.map { it.id })
        for (a in enAlts) {
            assertFalse(polish.containsMatchIn(a.label + a.workout.title + a.workout.description), a.label)
            assertTrue(a.label.startsWith("Shorter") || a.label.startsWith("Similar"), a.label)
        }
        assertTrue(plAlts.any { it.label.startsWith("Krótszy") || it.label.startsWith("Podobny") })
        val race = en.workouts.first { it.type == WorkoutType.RACE }
        assertEquals("A race has no substitutes.", Alternatives.options(race, en.paces).note)
        assertEquals("Start nie ma zamienników.", Alternatives.options(race, en.paces, null, Lang.PL).note)
    }
}
