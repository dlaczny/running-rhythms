package com.dlaczny.runningrhythms.data

import androidx.room.withTransaction
import com.dlaczny.runningrhythms.domain.Activity
import com.dlaczny.runningrhythms.domain.Athlete
import com.dlaczny.runningrhythms.domain.LegacyNotificationSettings
import com.dlaczny.runningrhythms.domain.NotificationSettings
import com.dlaczny.runningrhythms.domain.ChangeAuthor
import com.dlaczny.runningrhythms.domain.Dates
import com.dlaczny.runningrhythms.domain.GarminLink
import com.dlaczny.runningrhythms.domain.Matching
import com.dlaczny.runningrhythms.domain.Watch
import com.dlaczny.runningrhythms.domain.WatchQueue
import com.dlaczny.runningrhythms.domain.WatchSettings
import com.dlaczny.runningrhythms.domain.IsoDate
import com.dlaczny.runningrhythms.domain.Plan
import com.dlaczny.runningrhythms.domain.PlanDiff
import com.dlaczny.runningrhythms.domain.Snapshot
import com.dlaczny.runningrhythms.domain.Race
import com.dlaczny.runningrhythms.domain.ShoeData
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import com.dlaczny.runningrhythms.domain.Workout
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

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

    /** Called after the plan or its workouts changed, so the app can bring the Garmin calendar in line. */
    var onPlanChanged: (() -> Unit)? = null

    /**
     * Replaces the plan. A change made by the AI or Pace Insights is logged with the previous plan, so [undo] can
     * bring it back; the runner's own is when [alwaysLog] is set.
     */
    suspend fun savePlan(plan: Plan?, author: ChangeAuthor = ChangeAuthor.USER, summary: String = "Plan saved", alwaysLog: Boolean = false) {
        db.withTransaction {
            if (alwaysLog || author != ChangeAuthor.USER) log(author.name.lowercase(), summary)
            writePlan(plan)
        }
        onPlanChanged?.invoke()
    }

    /** Saves edited or newly linked workouts without touching the rest of the plan. */
    suspend fun saveWorkouts(
        workouts: List<Workout>,
        author: ChangeAuthor = ChangeAuthor.USER,
        summary: String = "Workouts changed",
        /** Log the change even when the user made it, so it can be undone. */
        alwaysLog: Boolean = false,
    ) {
        db.withTransaction {
            if (alwaysLog || author != ChangeAuthor.USER) log(author.name.lowercase(), summary)
            plans.upsertWorkouts(workouts.map { Rows.workout(it) })
        }
        onPlanChanged?.invoke()
    }

    private suspend fun writePlan(plan: Plan?) {
        val before = plan()
        val next = plan?.let { Watch.distrustOldLinks(it, before) }
        val rows = next?.let { Rows.fromPlan(it) }
        plans.replacePlan(rows?.plan, rows?.weeks.orEmpty(), rows?.workouts.orEmpty())
        val gone = Watch.orphans(before, next, Dates.today())
        if (gone.isNotEmpty()) updateWatchQueue { it.copy(remove = (it.remove + gone).distinct()) }
    }

    // ---------- Garmin calendar ----------

    /**
     * Records what is on the Garmin calendar for a workout, leaving the rest of it alone. A copy sent for a workout
     * that is no longer in the plan is queued for deletion.
     */
    suspend fun setGarminLink(workoutId: String, link: GarminLink?) = db.withTransaction {
        val row = plans.workout(workoutId)
        if (row != null) plans.upsertWorkouts(listOf(Rows.workout(Rows.workout(row).copy(garmin = link))))
        else if (link != null) updateWatchQueue { it.copy(remove = it.remove + link.workoutId) }
    }

    suspend fun watchQueue(): WatchQueue = settings.get(WATCH_QUEUE)?.let { runCatching { RrJson.decodeFromString(WatchQueue.serializer(), it) }.getOrNull() } ?: WatchQueue()

    suspend fun updateWatchQueue(change: (WatchQueue) -> WatchQueue) = db.withTransaction {
        settings.put(SettingRow(WATCH_QUEUE, RrJson.encodeToString(WatchQueue.serializer(), change(watchQueue()))))
    }

    /** Whether the coming days go to the watch by themselves. */
    suspend fun watchSettings(): WatchSettings = settings.get(WATCH)?.let { runCatching { RrJson.decodeFromString(WatchSettings.serializer(), it) }.getOrNull() } ?: WatchSettings()

    suspend fun saveWatchSettings(s: WatchSettings) {
        settings.put(SettingRow(WATCH, NotificationJson.encodeToString(WatchSettings.serializer(), s)))
        onPlanChanged?.invoke()
    }

    /** Logs a change that is not a plan change (such as the race list), keeping the plan for undo. */
    suspend fun logChange(author: ChangeAuthor, summary: String) = log(author.name.lowercase(), summary)

    private suspend fun log(author: String, summary: String) {
        val before = SnapshotCodec.encode(Snapshot(plan(), races(), shoes()))
        changes.add(ChangeRow(at = now().toString(), author = author, summary = summary, beforeJson = before))
        changes.prune(MAX_CHANGES)
    }

    /**
     * Packs the log entries older versions wrote in full and drops the oldest ones. The file only shrinks when it is
     * rebuilt, so that happens once, after there was something to pack.
     */
    suspend fun tidyChangeLog() {
        changes.prune(MAX_CHANGES)
        val old = changes.unpacked()
        if (old.isNotEmpty()) settings.put(SettingRow(SHRINK, "due"))
        for (id in old) changes.byId(id)?.beforeJson?.let { changes.setBefore(id, SnapshotCodec.pack(it)) }
        if (settings.get(SHRINK) == null) return
        val done = withContext(Dispatchers.IO) { runCatching { db.openHelper.writableDatabase.execSQL("VACUUM") }.isSuccess }
        if (done) settings.delete(SHRINK)
    }

    // ---------- change log ----------

    /** The latest log entries as they come, newest first. */
    fun observeChanges(limit: Int): Flow<List<LoggedChange>> =
        changes.observeLatest(limit).map { rows -> rows.map { LoggedChange(it.id, it.at, it.author, it.summary, it.undone) } }

    suspend fun changes(limit: Int = 50, withDiff: Boolean = false): List<LoggedChange> {
        if (!withDiff) return changes.latestHeads(limit).map { LoggedChange(it.id, it.at, it.author, it.summary, it.undone) }
        val rows = changes.latest(limit)
        // Each entry's "after" is the next entry's "before", or the current state for the newest.
        var after = Snapshot(plan(), races())
        val out = mutableListOf<LoggedChange>()
        for (r in rows) {
            val before = SnapshotCodec.decode(r.beforeJson)
            out += LoggedChange(r.id, r.at, r.author, r.summary, r.undone, PlanDiff.lines(before, after, lang = logTexts.lang))
            after = before
        }
        return out
    }

    /**
     * Puts back the plan, race list and shoes as they were before change [id], which undoes it and every later change.
     * Runs done since stay linked. The undo is itself logged, so it can be undone too.
     */
    suspend fun undo(id: Long, author: ChangeAuthor = ChangeAuthor.USER) {
        db.withTransaction {
            val row = changes.byId(id) ?: error("No change $id")
            check(!row.undone) { "Change $id was already undone" }
            val last = changes.latestHeads(1).first().id
            val later = changes.countLater(id)
            val texts = logTexts
            val what = texts.unwrapUndone(row.summary)?.let { texts.restored(it) } ?: texts.undone(row.summary)
            log(author.name.lowercase(), what + if (later > 0) texts.andLater(later) else "")
            val snap = SnapshotCodec.decode(row.beforeJson)
            writePlan(snap.plan?.withRuns())
            snap.races?.let { saveRaces(it) }
            snap.shoes?.let { saveShoes(it) }
            changes.markUndone(id, last)
        }
        onPlanChanged?.invoke()
    }

    /** This plan with the runs known now linked to it. */
    private suspend fun Plan.withRuns() = copy(workouts = Matching.matchActivities(workouts, activities()))

    // ---------- backup file ----------

    suspend fun exportBackup(appVersion: String): Backup = db.withTransaction {
        Backup(
            BACKUP_FORMAT_VERSION, now().toString(), appVersion, plan(), races(), activities(), shoes(), athlete(), insightsState(),
            notificationSettings(), watchSettings(),
        )
    }

    /**
     * Puts a backup in place of what the app has now; runs are added to the known ones. Logged, so the plan, races and
     * shoes from before can be brought back.
     */
    suspend fun importBackup(b: Backup, author: ChangeAuthor, summary: String) {
        db.withTransaction {
            log(author.name.lowercase(), summary)
            if (b.activities.isNotEmpty()) saveActivities(b.activities)
            writePlan(b.plan?.withRuns())
            saveRaces(b.races ?: b.plan?.profile?.races.orEmpty())
            b.shoes?.let { saveShoes(it) }
            b.athlete?.let { saveAthlete(it) }
            b.insights?.let { saveInsightsState(it) }
            b.watch?.let { saveWatchSettings(it) }
            if (b.plan != null) setOnboardingDone(true)
        }
        b.notifications?.let { saveNotificationSettings(it) }
        onPlanChanged?.invoke()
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

    suspend fun loadShoes(): ShoeData {
        // Shoes stored by a version before the forecast: their mileage counts as right from now on.
        if (shoes().shoes.any { it.countFrom == null }) saveShoes(shoes())
        return shoes().also { shoeData.value = it }
    }

    suspend fun saveShoes(shoes: ShoeData) {
        val data = shoes.stamped(shoes(), LocalDateTime.ofInstant(now(), ZoneId.systemDefault()).format(START_LOCAL))
        settings.put(SettingRow(SHOES, RrJson.encodeToString(ShoeData.serializer(), data)))
        shoeData.value = data
    }

    /** Shoes the runner was already told to replace: the replacement mileage at that time, by shoe id. */
    suspend fun shoesAnnounced(): Map<String, Double> =
        settings.get(SHOES_ANNOUNCED)?.let { runCatching { RrJson.decodeFromString(MapSerializer(String.serializer(), Double.serializer()), it) }.getOrNull() }.orEmpty()

    suspend fun setShoesAnnounced(limits: Map<String, Double>) =
        settings.put(SettingRow(SHOES_ANNOUNCED, RrJson.encodeToString(MapSerializer(String.serializer(), Double.serializer()), limits)))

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
        const val SHOES_ANNOUNCED = "shoesAnnounced"
        /** How Garmin writes a run's local start time. */
        val START_LOCAL: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss")
        const val INSIGHTS = "paceInsights"
        const val SHRINK = "shrinkDatabase"
        const val WATCH = "watchSettings"
        const val WATCH_QUEUE = "watchQueue"
        /** Log entries kept; at 10 to 20 KB each they stay far below the 25 MB Android backs up. */
        const val MAX_CHANGES = 100
    }
}
