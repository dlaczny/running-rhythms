package com.dlaczny.runningrhythms.data

import androidx.room.withTransaction
import com.dlaczny.runningrhythms.domain.Activity
import com.dlaczny.runningrhythms.domain.Athlete
import com.dlaczny.runningrhythms.domain.LegacyNotificationSettings
import com.dlaczny.runningrhythms.domain.NotificationSettings
import com.dlaczny.runningrhythms.domain.ChangeAuthor
import com.dlaczny.runningrhythms.domain.IsoDate
import com.dlaczny.runningrhythms.domain.Plan
import com.dlaczny.runningrhythms.domain.PlanDiff
import com.dlaczny.runningrhythms.domain.Snapshot
import com.dlaczny.runningrhythms.domain.Race
import com.dlaczny.runningrhythms.domain.ShoeData
import kotlinx.serialization.builtins.ListSerializer
import com.dlaczny.runningrhythms.domain.Workout
import java.time.Instant
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/** What the import changed. */

/** A logged change that can be undone. */
data class LoggedChange(val id: Long, val at: String, val author: String, val summary: String, val undone: Boolean, val diff: List<String> = emptyList())

/** The app's data on the phone. Every write goes through here. */
class Repository(private val db: RrDatabase, private val now: () -> Instant = Instant::now) {
    private val plans = db.plans()
    private val activityDao = db.activities()
    private val settings = db.settings()
    private val changes = db.changes()

    /** The words and language of what the repository writes into the change log; the app sets them from its resources. */
    @Volatile var logTexts: LogTexts = LogTexts.EN

    // ---------- plan ----------

    suspend fun plan(): Plan? {
        val head = plans.plan() ?: return null
        return Rows.toPlan(head, plans.weeks(), plans.workouts())
    }

    fun observePlan(): Flow<Plan?> = combine(plans.observePlan(), plans.observeWeeks(), plans.observeWorkouts()) { head, weeks, workouts ->
        head?.let { Rows.toPlan(it, weeks, workouts) }
    }

    /** The next [limit] workouts from [from] on, for the home screen and the widget. */
    fun observeUpcoming(from: IsoDate, limit: Int): Flow<List<Workout>> =
        plans.observeUpcoming(from, limit).map { rows -> rows.map { Rows.workout(it) } }

    /**
     * Replaces the plan. Changes not typed in by the user are logged with the previous plan, so
     * [undo] can bring it back.
     */
    suspend fun savePlan(plan: Plan?, author: ChangeAuthor = ChangeAuthor.USER, summary: String = "Plan saved") =
        db.withTransaction {
            if (author != ChangeAuthor.USER) log(author.name.lowercase(), summary)
            writePlan(plan)
        }

    /** Saves edited or newly linked workouts without touching the rest of the plan. */
    suspend fun saveWorkouts(
        workouts: List<Workout>,
        author: ChangeAuthor = ChangeAuthor.USER,
        summary: String = "Workouts changed",
        /** Log the change even when the user made it, so it can be undone. */
        alwaysLog: Boolean = false,
    ) =
        db.withTransaction {
            if (alwaysLog || author != ChangeAuthor.USER) log(author.name.lowercase(), summary)
            plans.upsertWorkouts(workouts.map { Rows.workout(it) })
        }

    private suspend fun writePlan(plan: Plan?) {
        val rows = plan?.let { Rows.fromPlan(it) }
        plans.replacePlan(rows?.plan, rows?.weeks.orEmpty(), rows?.workouts.orEmpty())
    }

    /** Logs a change that is not a plan change (such as the race list), keeping the plan for undo. */
    suspend fun logChange(author: ChangeAuthor, summary: String) = log(author.name.lowercase(), summary)

    private suspend fun log(author: String, summary: String) {
        val before = RrJson.encodeToString(Snapshot.serializer(), Snapshot(plan(), races(), shoes()))
        changes.add(ChangeRow(at = now().toString(), author = author, summary = summary, beforeJson = before))
    }

    /** The state before a logged change. Older entries kept only the plan. */
    private fun snapshotOf(json: String?): Snapshot {
        if (json == null) return Snapshot()
        return runCatching { RrJson.decodeFromString(Snapshot.serializer(), json).takeIf { it.plan != null || it.races != null || it.shoes != null } }.getOrNull()
            ?: runCatching { Snapshot(RrJson.decodeFromString(Plan.serializer(), json)) }.getOrDefault(Snapshot())
    }

    // ---------- change log ----------

    /** The latest log entries as they come, newest first. */
    fun observeChanges(limit: Int): Flow<List<LoggedChange>> =
        changes.observeLatest(limit).map { rows -> rows.map { LoggedChange(it.id, it.at, it.author, it.summary, it.undone) } }

    suspend fun changes(limit: Int = 50, withDiff: Boolean = false): List<LoggedChange> {
        val rows = changes.latest(limit)
        if (!withDiff) return rows.map { LoggedChange(it.id, it.at, it.author, it.summary, it.undone) }
        // Each entry's "after" is the next entry's "before", or the current state for the newest.
        var after = Snapshot(plan(), races())
        val out = mutableListOf<LoggedChange>()
        val newer = changes.latest(Int.MAX_VALUE).filter { r -> rows.isNotEmpty() && r.id > rows.first().id }.minByOrNull { it.id }
        if (newer != null) after = snapshotOf(newer.beforeJson)
        for (r in rows) {
            val before = snapshotOf(r.beforeJson)
            out += LoggedChange(r.id, r.at, r.author, r.summary, r.undone, PlanDiff.lines(before, after, lang = logTexts.lang))
            after = before
        }
        return out
    }

    /**
     * Puts back the plan and race list as they were before change [id], which undoes it and every
     * later change. The undo is itself logged, so it can be undone too.
     */
    suspend fun undo(id: Long, author: ChangeAuthor = ChangeAuthor.USER) = db.withTransaction {
        val all = changes.latest(Int.MAX_VALUE)
        val row = all.firstOrNull { it.id == id } ?: error("No change $id")
        check(!row.undone) { "Change $id was already undone" }
        val later = all.count { it.id > id && !it.undone }
        val texts = logTexts
        val what = texts.unwrapUndone(row.summary)?.let { texts.restored(it) } ?: texts.undone(row.summary)
        log(author.name.lowercase(), what + if (later > 0) texts.andLater(later) else "")
        val snap = snapshotOf(row.beforeJson)
        writePlan(snap.plan)
        snap.races?.let { saveRaces(it) }
        snap.shoes?.let { saveShoes(it) }
        all.filter { it.id >= id && !it.undone }.forEach { changes.markUndone(it.id) }
    }

    // ---------- Garmin runs ----------

    suspend fun activities(): List<Activity> = activityDao.all().map { Rows.activity(it) }

    fun observeActivities(): Flow<List<Activity>> = activityDao.observeAll().map { rows -> rows.map { Rows.activity(it) } }

    suspend fun saveActivities(list: List<Activity>) = activityDao.upsert(list.map { Rows.activity(it) })

    suspend fun lastSyncAt(): String? = settings.get(LAST_SYNC)

    suspend fun setLastSyncAt(at: String) = settings.put(SettingRow(LAST_SYNC, at))

    /** What the app last knew of the Garmin connection: "on", "off", "expired", or null when never recorded. */
    suspend fun garminLink(): String? = settings.get(GARMIN_LINK)

    suspend fun setGarminLink(value: String) = settings.put(SettingRow(GARMIN_LINK, value))

    /** When the app last asked GitHub for a newer release, as an ISO instant. */
    suspend fun updateCheckedAt(): String? = settings.get(UPDATE_CHECKED)

    suspend fun setUpdateCheckedAt(at: String) = settings.put(SettingRow(UPDATE_CHECKED, at))

    /** What the Garmin account last said about the runner (predictions, VO2max, records, heart rate). */
    suspend fun athlete(): Athlete? = settings.get(ATHLETE)?.let { runCatching { RrJson.decodeFromString(Athlete.serializer(), it) }.getOrNull() }

    suspend fun saveAthlete(a: Athlete) = settings.put(SettingRow(ATHLETE, RrJson.encodeToString(Athlete.serializer(), a)))

    /** The runner's list of races, past and future, which the plan is built from. Null before the first save. */
    suspend fun races(): List<Race>? = settings.get(RACES)?.let { runCatching { RrJson.decodeFromString(ListSerializer(Race.serializer()), it) }.getOrNull() }

    private val raceList = MutableStateFlow<List<Race>?>(null)

    /** The race list as it changes, whoever changes it (the app or the AI). Null until first read. */
    val racesFlow: StateFlow<List<Race>?> get() = raceList

    suspend fun loadRaces(): List<Race>? = races().also { raceList.value = it }

    suspend fun saveRaces(list: List<Race>) {
        val sorted = list.sortedBy { it.date }
        settings.put(SettingRow(RACES, RrJson.encodeToString(ListSerializer(Race.serializer()), sorted)))
        raceList.value = sorted
    }

    // ---------- notifications ----------

    /** Called after the notification settings changed, so the app can reschedule its reminders. */
    var onNotificationSettingsChanged: (() -> Unit)? = null

    suspend fun notificationSettings(): NotificationSettings =
        settings.get(NOTIFICATIONS)?.let { runCatching { RrJson.decodeFromString(NotificationSettings.serializer(), it) }.getOrNull() }
            ?: settings.get(NOTIFICATIONS_LEGACY)?.let { runCatching { RrJson.decodeFromString(LegacyNotificationSettings.serializer(), it).upgrade() }.getOrNull() }
            ?: NotificationSettings()

    suspend fun saveNotificationSettings(s: NotificationSettings) {
        settings.put(SettingRow(NOTIFICATIONS, NotificationJson.encodeToString(NotificationSettings.serializer(), s)))
        onNotificationSettingsChanged?.invoke()
    }

    // ---------- shoes ----------

    suspend fun shoes(): ShoeData = settings.get(SHOES)?.let { runCatching { RrJson.decodeFromString(ShoeData.serializer(), it) }.getOrNull() } ?: ShoeData()

    private val shoeData = MutableStateFlow<ShoeData?>(null)

    /** The shoe data as it changes, whoever changes it. Null until first read. */
    val shoesFlow: StateFlow<ShoeData?> get() = shoeData

    suspend fun loadShoes(): ShoeData = shoes().also { shoeData.value = it }

    suspend fun saveShoes(data: ShoeData) {
        settings.put(SettingRow(SHOES, RrJson.encodeToString(ShoeData.serializer(), data)))
        shoeData.value = data
    }

    // ---------- Pace Insights ----------

    suspend fun insightsState(): com.dlaczny.runningrhythms.domain.InsightsState =
        settings.get(INSIGHTS)?.let { runCatching { RrJson.decodeFromString(com.dlaczny.runningrhythms.domain.InsightsState.serializer(), it) }.getOrNull() }
            ?: com.dlaczny.runningrhythms.domain.InsightsState()

    suspend fun saveInsightsState(s: com.dlaczny.runningrhythms.domain.InsightsState) =
        settings.put(SettingRow(INSIGHTS, RrJson.encodeToString(com.dlaczny.runningrhythms.domain.InsightsState.serializer(), s)))

    // ---------- first start ----------

    /** True once the welcome screens were finished or skipped, or when a plan already existed. */
    suspend fun onboardingDone(): Boolean = settings.get(ONBOARDING) == "done"

    suspend fun setOnboardingDone(done: Boolean) =
        if (done) settings.put(SettingRow(ONBOARDING, "done")) else settings.delete(ONBOARDING)

    private companion object {
        const val LAST_SYNC = "lastSyncAt"
        const val GARMIN_LINK = "garminLink"
        const val UPDATE_CHECKED = "updateCheckedAt"
        const val ATHLETE = "garminAthlete"
        const val RACES = "races"
        const val ONBOARDING = "onboarding"
        const val NOTIFICATIONS = "notificationSettings"
        /** Up to 1.0.0: two reminders, off by default. */
        const val NOTIFICATIONS_LEGACY = "notifications"
        const val SHOES = "shoes"
        const val INSIGHTS = "paceInsights"
    }
}
