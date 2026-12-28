package com.dlaczny.runningrhythms.hostmode

import com.dlaczny.runningrhythms.currentLang

import android.content.Context
import com.dlaczny.runningrhythms.data.BackupException
import com.dlaczny.runningrhythms.data.BackupFormat
import com.dlaczny.runningrhythms.data.Repository
import com.dlaczny.runningrhythms.domain.Activity
import com.dlaczny.runningrhythms.domain.ChangeAuthor
import com.dlaczny.runningrhythms.domain.Dates
import com.dlaczny.runningrhythms.domain.Lang
import com.dlaczny.runningrhythms.domain.Plan
import com.dlaczny.runningrhythms.domain.Race
import com.dlaczny.runningrhythms.domain.Athlete
import com.dlaczny.runningrhythms.Replanner
import com.dlaczny.runningrhythms.host.BestTimeInfo
import com.dlaczny.runningrhythms.host.CalendarInfo
import com.dlaczny.runningrhythms.host.ChangeInfo
import com.dlaczny.runningrhythms.host.FutureGuard
import com.dlaczny.runningrhythms.host.HostServer
import com.dlaczny.runningrhythms.host.HostStatus
import com.dlaczny.runningrhythms.host.PlanAccess
import com.dlaczny.runningrhythms.host.PlanTools
import com.dlaczny.runningrhythms.host.ProposalBox
import com.dlaczny.runningrhythms.host.ToolException
import java.time.Instant
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** The phone's plan, as the host server sees it. Changes by the AI are logged with the plan before them. */
class RepositoryAccess(
    private val repo: Repository, private val replanner: Replanner, private val calendar: com.dlaczny.runningrhythms.GarminCalendar, private val sync: com.dlaczny.runningrhythms.ActivitySync,
    private val garminSignedIn: () -> Boolean = { false },
    private val appStatus: suspend () -> com.dlaczny.runningrhythms.host.AppStatusInfo = { com.dlaczny.runningrhythms.host.AppStatusInfo() },
    private val bestTimes: com.dlaczny.runningrhythms.BestTimeFinder? = null,
    private val version: String = "",
) : PlanAccess {
    private val paceOffers = com.dlaczny.runningrhythms.PaceOffers(repo, replanner)
    override val lang: Lang get() = currentLang()
    override suspend fun plan(): Plan? = repo.plan()
    override suspend fun activities(): List<Activity> = repo.activities()
    override suspend fun saveByAi(plan: Plan, summary: String) = repo.savePlan(plan, ChangeAuthor.AI, summary)
    override suspend fun changes(limit: Int, withDiff: Boolean) = repo.changes(limit, withDiff).map { ChangeInfo(it.id, it.at, it.author, it.summary, it.undone, it.diff) }
    override suspend fun undo(id: Long) = repo.undo(id, ChangeAuthor.AI)
    override suspend fun races(): List<Race> = repo.racesFlow.value ?: repo.loadRaces() ?: repo.plan()?.profile?.races.orEmpty()
    override suspend fun saveRacesByAi(races: List<Race>, summary: String) {
        repo.logChange(ChangeAuthor.AI, summary) // first, so the log keeps the races as they were
        repo.saveRaces(races)
    }
    override suspend fun shoes() = repo.shoesFlow.value ?: repo.loadShoes()
    override suspend fun saveShoesByAi(data: com.dlaczny.runningrhythms.domain.ShoeData, summary: String) {
        repo.logChange(ChangeAuthor.AI, summary)
        repo.saveShoes(data)
    }
    override suspend fun regenerateByAi(summary: String, keepManual: Boolean): String = replanner.regenerate(ChangeAuthor.AI, summary, null, keepManual)
    override suspend fun regenerateFromActualByAi(summary: String, weeklyKm: Double, keepManual: Boolean): String =
        replanner.regenerate(ChangeAuthor.AI, summary, null, keepManual, fromActualKm = weeklyKm)
    override suspend fun updateProfileByAi(profile: com.dlaczny.runningrhythms.domain.Profile, summary: String): String =
        replanner.regenerate(ChangeAuthor.AI, summary, profile)
    override suspend fun planPdf(from: String?, to: String?): ByteArray? {
        val plan = repo.plan() ?: return null
        return com.dlaczny.runningrhythms.pdf.PlanPdf.render(com.dlaczny.runningrhythms.domain.PlanDocument.build(plan, currentLang(), from, to))
    }
    override suspend fun insightsState() = repo.insightsState()
    override suspend fun acceptPaceOfferByAi(offer: com.dlaczny.runningrhythms.domain.PaceOffer, summary: String): String =
        paceOffers.accept(offer, ChangeAuthor.AI, summary)
    override suspend fun declinePaceOfferByAi(offer: com.dlaczny.runningrhythms.domain.PaceOffer, reason: String) =
        paceOffers.decline(offer, ChangeAuthor.AI, reason)
    override suspend fun acceptRaceOfferByAi(offer: com.dlaczny.runningrhythms.domain.RaceOffer, summary: String): String = paceOffers.accept(offer, ChangeAuthor.AI, summary)
    override suspend fun declineRaceOfferByAi(offer: com.dlaczny.runningrhythms.domain.RaceOffer) = paceOffers.decline(offer, ChangeAuthor.AI)
    override suspend fun watchSettings() = repo.watchSettings()
    override suspend fun saveWatchSettings(settings: com.dlaczny.runningrhythms.domain.WatchSettings) = repo.saveWatchSettings(settings)
    override suspend fun watchRemovalsLeft(): Int = repo.watchQueue().remove.size
    override suspend fun sendToWatch(ids: List<String>, until: String?): Int {
        for (id in ids) calendar.push(id)
        val r = calendar.update(until)
        r.error?.let { throw it }
        return ids.size + r.sent
    }
    override suspend fun removeFromWatch(id: String) { calendar.remove(id) }
    override suspend fun exportBackup(): String = BackupFormat.encode(repo.exportBackup(version))
    override suspend fun importBackupByAi(text: String, summary: String) {
        val b = try { BackupFormat.decode(text) } catch (e: BackupException) { throw ToolException(e.message ?: "The backup cannot be read.") }
        val restored = b.plan ?: throw ToolException("The backup has no plan.")
        // History is read-only for the AI: only what lies ahead comes from the backup.
        val today = Dates.today()
        val past = repo.plan()?.workouts.orEmpty().filter { it.date < today || it.completedActivityId != null }
        val doneDays = past.filter { it.completedActivityId != null }.map { it.date }.toSet()
        val ahead = restored.workouts.filter { it.date >= today && it.date !in doneDays && it.completedActivityId == null }
        val plan = restored.copy(workouts = (past + ahead).distinctBy { it.id }.sortedBy { it.date })
        repo.importBackup(b.copy(plan = plan, activities = emptyList(), athlete = null, insights = null), ChangeAuthor.AI, summary)
    }
    override suspend fun athlete(): Athlete? = repo.athlete()
    override suspend fun syncRuns(): String = sync.sync().message
    override suspend fun onboardingDone(): Boolean = repo.onboardingDone()
    override suspend fun setOnboardingDone(done: Boolean) = repo.setOnboardingDone(done)
    override suspend fun notificationSettings() = repo.notificationSettings()
    override suspend fun saveNotificationSettings(settings: com.dlaczny.runningrhythms.domain.NotificationSettings) = repo.saveNotificationSettings(settings)
    override suspend fun bestRunTime(date: String, durationSec: Double, notBefore: java.time.LocalDateTime?): BestTimeInfo {
        val r = bestTimes?.find(date, durationSec, repo.notificationSettings().bestTime, notBefore) ?: return BestTimeInfo()
        return BestTimeInfo(r.best, r.weatherMissing, r.calendarBlocked)
    }
    override suspend fun findPlaces(name: String) = bestTimes?.places(name).orEmpty()
    override suspend fun calendarAllowed(): Boolean = bestTimes?.calendarAllowed() ?: false
    override suspend fun calendars(): List<CalendarInfo> = bestTimes?.calendars().orEmpty().map { CalendarInfo(it.id, it.name, it.visible) }
    override suspend fun garminConnected(): Boolean = garminSignedIn()
    override suspend fun appStatus(): com.dlaczny.runningrhythms.host.AppStatusInfo = appStatus.invoke()
    override suspend fun createPlanByAi(profile: com.dlaczny.runningrhythms.domain.Profile, summary: String): String {
        val withPaces = profile.copy(paceState = profile.paceState ?: com.dlaczny.runningrhythms.domain.PaceStates.fromRecentRace(profile.recentRace))
        val plan = com.dlaczny.runningrhythms.domain.Generator.generatePlan(withPaces, com.dlaczny.runningrhythms.domain.GenerateOptions(lang = currentLang()))
        val matched = plan.copy(workouts = com.dlaczny.runningrhythms.domain.Matching.matchActivities(plan.workouts, repo.activities()))
        repo.savePlan(matched, ChangeAuthor.AI, summary)
        repo.saveRaces(profile.races)
        repo.setOnboardingDone(true)
        return com.dlaczny.runningrhythms.Txt.s(com.dlaczny.runningrhythms.R.string.plan_ready, plan.weeks.size, plan.workouts.size)
    }
}

/**
 * Starts and stops the host server. It runs only while its screen is open: no service, no
 * notification, nothing in the background.
 */
class HostController(
    context: Context, private val repo: Repository, private val replanner: Replanner, private val calendar: com.dlaczny.runningrhythms.GarminCalendar, private val sync: com.dlaczny.runningrhythms.ActivitySync, private val version: String,
    private val garminSignedIn: () -> Boolean = { false },
    private val appStatus: suspend () -> com.dlaczny.runningrhythms.host.AppStatusInfo = { com.dlaczny.runningrhythms.host.AppStatusInfo() },
    private val bestTimes: com.dlaczny.runningrhythms.BestTimeFinder? = null,
) {
    private val prefs = context.getSharedPreferences("host", Context.MODE_PRIVATE)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var server: HostServer? = null
    private var watch: Job? = null

    val proposals = ProposalBox()

    private val state = MutableStateFlow(HostStatus())
    val status: StateFlow<HostStatus> get() = state

    private val started = MutableStateFlow<String?>(null)

    /** When the current (or last) session started, to list what the AI changed in it. */
    val sessionStartedAt: StateFlow<String?> get() = started

    /** The secret the AI must send. Made once, kept on the phone. */
    fun token(): String = prefs.getString(TOKEN, null) ?: newToken()

    /** Replaces the token, so a PC that had the old one can no longer connect. */
    fun newToken(): String = HostServer.newToken().also { prefs.edit().putString(TOKEN, it).apply() }

    suspend fun start() = withContext(Dispatchers.IO) {
        if (server != null) return@withContext
        val s = HostServer(
            PlanTools(RepositoryAccess(repo, replanner, calendar, sync, garminSignedIn, appStatus, bestTimes, version), FutureGuard { Dates.today() }, proposals),
            token(),
            version,
        )
        val ok = s.start()
        state.value = s.status.value
        if (!ok) return@withContext
        server = s
        started.value = Instant.now().toString()
        proposals.clear()
        watch = scope.launch { s.status.collect { state.value = it } }
    }

    fun stop() {
        val s = server ?: return
        server = null
        watch?.cancel()
        s.stop()
        state.value = s.status.value
    }

    suspend fun changesThisSession(): List<ChangeInfo> {
        val since = started.value ?: return emptyList()
        return repo.changes(100).filter { it.author == "ai" && it.at >= since }.map { ChangeInfo(it.id, it.at, it.author, it.summary, it.undone) }
    }

    suspend fun undo(id: Long) = repo.undo(id)

    private companion object {
        const val TOKEN = "token"
    }
}
