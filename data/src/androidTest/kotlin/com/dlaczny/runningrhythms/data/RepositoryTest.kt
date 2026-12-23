package com.dlaczny.runningrhythms.data

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.dlaczny.runningrhythms.domain.ChangeAuthor
import com.dlaczny.runningrhythms.domain.Generator
import com.dlaczny.runningrhythms.domain.Level
import com.dlaczny.runningrhythms.domain.Profile
import com.dlaczny.runningrhythms.domain.Race
import com.dlaczny.runningrhythms.domain.RaceDistance
import com.dlaczny.runningrhythms.domain.RacePriority
import com.dlaczny.runningrhythms.domain.RecentRace
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class RepositoryTest {
    private lateinit var db: RrDatabase
    private lateinit var repo: Repository

    private val profile = Profile(
        name = "Test",
        races = listOf(Race(id = "h1", date = "2027-04-18", distance = RaceDistance.HALF, priority = RacePriority.A)),
        recentRace = RecentRace(10.0, 2880.0), currentWeeklyKm = 25.0, longestRecentRunKm = 12.0,
        runDays = listOf(1, 3, 4, 6), longRunDay = 6, level = Level.INTERMEDIATE, startDate = "2026-12-16",
    )

    @Before fun open() {
        db = RrDatabase.inMemory(InstrumentationRegistry.getInstrumentation().targetContext)
        repo = Repository(db)
    }

    @After fun close() = db.close()

    @Test fun planRoundTrip() = runTest {
        assertNull(repo.plan())
        val plan = Generator.generatePlan(profile)
        repo.savePlan(plan)
        assertEquals(plan, repo.plan())
        assertEquals(plan, repo.observePlan().first())
        val next = repo.observeUpcoming("2027-01-01", 3).first()
        assertEquals(plan.workouts.filter { it.date >= "2027-01-01" }.take(3), next)
    }

    @Test fun aiChangeCanBeUndone() = runTest {
        val plan = Generator.generatePlan(profile)
        repo.savePlan(plan)
        val moved = plan.workouts.first().copy(date = "2026-12-31")
        repo.saveWorkouts(listOf(moved), ChangeAuthor.AI, "Moved a run")
        assertEquals("2026-12-31", repo.plan()!!.workouts.first { it.id == moved.id }.date)
        val change = repo.changes().first()
        assertEquals("ai", change.author)
        repo.undo(change.id)
        assertEquals(plan, repo.plan())
        assertTrue(repo.changes().first { it.id == change.id }.undone)
    }
}
