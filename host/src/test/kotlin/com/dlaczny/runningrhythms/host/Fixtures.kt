package com.dlaczny.runningrhythms.host

import com.dlaczny.runningrhythms.domain.Activity
import com.dlaczny.runningrhythms.domain.GenerateOptions
import com.dlaczny.runningrhythms.domain.Generator
import com.dlaczny.runningrhythms.domain.Level
import com.dlaczny.runningrhythms.domain.Plan
import com.dlaczny.runningrhythms.domain.Profile
import com.dlaczny.runningrhythms.domain.Race
import com.dlaczny.runningrhythms.domain.RaceDistance
import com.dlaczny.runningrhythms.domain.RacePriority
import com.dlaczny.runningrhythms.domain.RecentRace
import com.dlaczny.runningrhythms.domain.Workout
import java.time.Instant
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

const val TODAY = "2026-12-21"

/** An in-memory phone: a plan, runs and a change log whose undo restores the previous plan. */
class FakeAccess(var plan: Plan?, var runs: List<Activity> = emptyList(), var raceList: List<Race> = plan?.profile?.races.orEmpty()) : PlanAccess {
    var regenerated = 0

    override suspend fun races() = raceList

    var shoeData = com.dlaczny.runningrhythms.domain.ShoeData()
    override suspend fun shoes() = shoeData
    override suspend fun saveShoesByAi(data: com.dlaczny.runningrhythms.domain.ShoeData, summary: String) {
        record("ai", summary)
        shoeData = data
    }

    override suspend fun saveRacesByAi(races: List<Race>, summary: String) {
        record("ai", summary)
        raceList = races
    }

    override suspend fun regenerateByAi(summary: String, keepManual: Boolean): String {
        val p = plan ?: error("no plan")
        record("ai", summary)
        plan = com.dlaczny.runningrhythms.domain.Replan.regenerate(p, p.profile, raceList, TODAY, runs, keepManual = keepManual).plan
        regenerated++
        return "ok"
    }

    override suspend fun regenerateFromActualByAi(summary: String, weeklyKm: Double, keepManual: Boolean): String {
        val p = plan ?: error("no plan")
        record("ai", summary)
        plan = com.dlaczny.runningrhythms.domain.Replan.regenerate(p, p.profile.copy(currentWeeklyKm = weeklyKm), raceList, TODAY, runs, keepManual = keepManual, restart = true).plan
        regenerated++
        return "ok"
    }

    override suspend fun athlete(): com.dlaczny.runningrhythms.domain.Athlete? = null

    override suspend fun syncRuns(): String = "ok"

    override suspend fun updateProfileByAi(profile: com.dlaczny.runningrhythms.domain.Profile, summary: String): String {
        val p = plan ?: error("no plan")
        record("ai", summary)
        plan = com.dlaczny.runningrhythms.domain.Replan.regenerate(p, profile, raceList, TODAY, runs).plan
        return "ok"
    }

    var notif = com.dlaczny.runningrhythms.domain.NotificationSettings()
    override suspend fun notificationSettings() = notif
    override suspend fun saveNotificationSettings(settings: com.dlaczny.runningrhythms.domain.NotificationSettings) { notif = settings }
    var insights = com.dlaczny.runningrhythms.domain.InsightsState()
    override suspend fun insightsState() = insights
    override suspend fun acceptPaceOfferByAi(offer: com.dlaczny.runningrhythms.domain.PaceOffer, summary: String): String {
        val p = plan ?: error("no plan")
        record("ai", summary)
        plan = com.dlaczny.runningrhythms.domain.Replan.regenerate(p, p.profile, raceList, TODAY, runs, paceShift = mapOf(offer.source to offer.vdotDelta)).plan
        insights = com.dlaczny.runningrhythms.domain.PaceInsights.afterDecision(p, insights, offer, "accepted", com.dlaczny.runningrhythms.domain.ChangeAuthor.AI, "t", TODAY)
        return "ok"
    }
    override suspend fun declinePaceOfferByAi(offer: com.dlaczny.runningrhythms.domain.PaceOffer, reason: String) {
        insights = com.dlaczny.runningrhythms.domain.PaceInsights.afterDecision(plan!!, insights, offer, "declined", com.dlaczny.runningrhythms.domain.ChangeAuthor.AI, "t", TODAY, reason)
    }

    var watch = com.dlaczny.runningrhythms.domain.WatchSettings()
    val sent = mutableListOf<Pair<List<String>, String?>>()
    override suspend fun watchSettings() = watch
    override suspend fun saveWatchSettings(settings: com.dlaczny.runningrhythms.domain.WatchSettings) { watch = settings }
    override suspend fun sendToWatch(ids: List<String>, until: String?): Int { sent += ids to until; return ids.size }
    override suspend fun removeFromWatch(id: String) {
        plan = plan!!.copy(workouts = plan!!.workouts.map { if (it.id == id) it.copy(garmin = null) else it })
    }
    var imported: String? = null
    override suspend fun exportBackup() = """{"formatVersion":1}"""
    override suspend fun importBackupByAi(text: String, summary: String) { record("ai", summary); imported = text }
    override suspend fun acceptRaceOfferByAi(offer: com.dlaczny.runningrhythms.domain.RaceOffer, summary: String): String {
        val p = plan ?: error("no plan")
        record("ai", summary)
        plan = com.dlaczny.runningrhythms.domain.Replan.regenerate(p, p.profile, raceList, TODAY, runs, paceShift = offer.shifts).plan
        insights = com.dlaczny.runningrhythms.domain.RaceResults.afterDecision(p, insights, offer, true, com.dlaczny.runningrhythms.domain.ChangeAuthor.AI, "t", TODAY)
        return "ok"
    }
    override suspend fun declineRaceOfferByAi(offer: com.dlaczny.runningrhythms.domain.RaceOffer) {
        insights = com.dlaczny.runningrhythms.domain.RaceResults.afterDecision(plan!!, insights, offer, false, com.dlaczny.runningrhythms.domain.ChangeAuthor.AI, "t", TODAY)
    }

    var onboarding = false
    var garmin = false
    override suspend fun onboardingDone() = onboarding
    override suspend fun setOnboardingDone(done: Boolean) { onboarding = done }
    override suspend fun garminConnected() = garmin
    override suspend fun createPlanByAi(profile: com.dlaczny.runningrhythms.domain.Profile, summary: String): String {
        record("ai", summary)
        plan = Generator.generatePlan(profile.copy(paceState = com.dlaczny.runningrhythms.domain.PaceStates.fromRecentRace(profile.recentRace)))
        raceList = profile.races
        onboarding = true
        return "created"
    }

    private data class Entry(val info: ChangeInfo, val before: Plan?)

    private val log = mutableListOf<Entry>()
    private var nextId = 1L
    var saves = 0

    override suspend fun plan() = plan
    override suspend fun activities() = runs

    override suspend fun saveByAi(plan: Plan, summary: String) {
        record("ai", summary)
        this.plan = plan
        saves++
    }

    private fun record(author: String, summary: String) {
        log += Entry(ChangeInfo(nextId++, Instant.now().toString(), author, summary, false), plan)
    }

    override suspend fun changes(limit: Int, withDiff: Boolean) = log.asReversed().take(limit).map { it.info }

    override suspend fun undo(id: Long) {
        val i = log.indexOfFirst { it.info.id == id }
        val before = log[i].before
        record("ai", "Undone: ${log[i].info.summary}")
        plan = before
        for (j in 0 until log.size - 1) if (log[j].info.id >= id) log[j] = log[j].copy(info = log[j].info.copy(undone = true))
    }
}

fun testPlan(): Plan {
    val half = Race(id = "h1", name = "Test Half", date = "2027-04-18", distance = RaceDistance.HALF, priority = RacePriority.A)
    val profile = Profile(
        name = "Test", races = listOf(half), recentRace = RecentRace(5.0, 1440.0), currentWeeklyKm = 25.0,
        longestRecentRunKm = 12.0, runDays = listOf(1, 3, 4, 6), longRunDay = 6, level = Level.INTERMEDIATE, startDate = "2026-12-14",
    )
    var n = 0
    return Generator.generatePlan(profile, GenerateOptions(newId = { "w${n++}" }))
}

fun args(vararg pairs: Pair<String, String>): JsonObject = buildJsonObject { for ((k, v) in pairs) put(k, v) }

fun Plan.future(): List<Workout> = workouts.filter { it.date >= TODAY && it.raceId == null }
