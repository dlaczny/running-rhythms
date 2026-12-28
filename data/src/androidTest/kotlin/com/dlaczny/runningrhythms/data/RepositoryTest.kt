package com.dlaczny.runningrhythms.data

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.dlaczny.runningrhythms.domain.Activity
import com.dlaczny.runningrhythms.domain.ChangeAuthor
import com.dlaczny.runningrhythms.domain.Dates
import com.dlaczny.runningrhythms.domain.GarminLink
import com.dlaczny.runningrhythms.domain.Generator
import com.dlaczny.runningrhythms.domain.Level
import com.dlaczny.runningrhythms.domain.Profile
import com.dlaczny.runningrhythms.domain.Race
import com.dlaczny.runningrhythms.domain.RaceDistance
import com.dlaczny.runningrhythms.domain.RacePriority
import com.dlaczny.runningrhythms.domain.RecentRace
import com.dlaczny.runningrhythms.domain.Watch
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

    @Test fun undoKeepsRunsDoneSince() = runTest {
        val plan = Generator.generatePlan(profile)
        repo.savePlan(plan)
        val (a, b) = plan.workouts
        repo.saveWorkouts(listOf(b.movedTo("2026-12-31")), ChangeAuthor.USER, "Moved a run", alwaysLog = true)
        repo.saveActivities(listOf(Activity(7, "Run", "${a.date} 07:00:00", "running", a.plannedKm * 1000, 1800.0)))
        repo.saveWorkouts(listOf(a.copy(completedActivityId = 7)))
        repo.undo(repo.changes().first().id)
        val after = repo.plan()!!.workouts.associateBy { it.id }
        assertEquals(b.date, after.getValue(b.id).date)
        assertEquals(7L, after.getValue(a.id).completedActivityId)
    }

    @Test fun workoutsThatLeaveThePlanAreQueuedForDeletion() = runTest {
        val today = Dates.today()
        val plan = Generator.generatePlan(profile.copy(startDate = today, races = listOf(profile.races.first().copy(date = Dates.addDays(today, 100)))))
        val w = plan.workouts.first { it.date > today }
        repo.savePlan(plan)
        repo.setGarminLink(w.id, GarminLink(55, w.date, "t", Watch.contentKey(w)))
        repo.savePlan(plan.copy(workouts = plan.workouts.filter { it.id != w.id }), ChangeAuthor.AI, "Removed")
        assertEquals(listOf(55L), repo.watchQueue().remove)
    }

    @Test fun backupRoundTrip() = runTest {
        val plan = Generator.generatePlan(profile)
        repo.savePlan(plan)
        repo.saveRaces(profile.races)
        repo.saveActivities(listOf(Activity(7, "Run", "2026-12-17 07:00:00", "running", 5000.0, 1800.0)))
        val file = BackupFormat.encode(repo.exportBackup("1.3.0"))
        repo.savePlan(plan.copy(workouts = plan.workouts.take(3)), ChangeAuthor.USER, "Cut", alwaysLog = true)
        repo.importBackup(BackupFormat.decode(file), ChangeAuthor.USER, "Restored")
        assertEquals(plan.workouts.map { it.id to it.date }, repo.plan()!!.workouts.map { it.id to it.date })
        assertEquals(profile.races, repo.races())
        assertEquals(1, repo.activities().size)
        repo.undo(repo.changes().first().id)
        assertEquals(3, repo.plan()!!.workouts.size)
    }

    @Test fun theChangeLogStaysSmall() = runTest {
        val plan = Generator.generatePlan(profile)
        repo.savePlan(plan)
        val w = plan.workouts.first()
        repeat(105) { i -> repo.saveWorkouts(listOf(w.copy(note = "$i")), ChangeAuthor.AI, "Change $i") }
        val log = repo.changes(500)
        assertEquals(100, log.size)
        assertEquals("Change 104", log.first().summary)
    }
}
