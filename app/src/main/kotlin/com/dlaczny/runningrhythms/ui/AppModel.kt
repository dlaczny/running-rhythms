package com.dlaczny.runningrhythms.ui

import com.dlaczny.runningrhythms.currentLang

import com.dlaczny.runningrhythms.R
import com.dlaczny.runningrhythms.Txt
import com.dlaczny.runningrhythms.UpdateChecker
import com.dlaczny.runningrhythms.domain.GarminSignInState
import com.dlaczny.runningrhythms.domain.UpdateResult

import com.dlaczny.runningrhythms.ActivitySync
import com.dlaczny.runningrhythms.SyncOutcome
import com.dlaczny.runningrhythms.data.Repository
import com.dlaczny.runningrhythms.domain.Activity
import com.dlaczny.runningrhythms.domain.Alternatives
import com.dlaczny.runningrhythms.domain.Dates
import com.dlaczny.runningrhythms.domain.Fitness
import com.dlaczny.runningrhythms.domain.FitnessEstimate
import com.dlaczny.runningrhythms.domain.Exercise
import com.dlaczny.runningrhythms.domain.Exercises
import com.dlaczny.runningrhythms.domain.Strength
import com.dlaczny.runningrhythms.domain.SupportSession
import com.dlaczny.runningrhythms.domain.SupportSettings
import kotlinx.coroutines.sync.withLock
import com.dlaczny.runningrhythms.domain.GenerateOptions
import com.dlaczny.runningrhythms.domain.Generator
import com.dlaczny.runningrhythms.domain.Matching
import com.dlaczny.runningrhythms.domain.PaceStates
import com.dlaczny.runningrhythms.domain.Plan
import com.dlaczny.runningrhythms.domain.Profile
import com.dlaczny.runningrhythms.domain.Workout
import com.dlaczny.runningrhythms.domain.Race
import com.dlaczny.runningrhythms.domain.Replan
import com.dlaczny.runningrhythms.domain.ChangeAuthor
import com.dlaczny.runningrhythms.domain.Durations
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.first
import com.dlaczny.runningrhythms.domain.Athlete
import com.dlaczny.runningrhythms.garmin.GarminAthlete
import com.dlaczny.runningrhythms.garmin.GarminAuthException
import com.dlaczny.runningrhythms.garmin.GarminClient
import com.dlaczny.runningrhythms.garmin.GarminException
import com.dlaczny.runningrhythms.garmin.GarminRateLimited
import com.dlaczny.runningrhythms.garmin.GarminService
import com.dlaczny.runningrhythms.garmin.GarminSignInExpired
import com.dlaczny.runningrhythms.garmin.GarminSignInRequired
import com.dlaczny.runningrhythms.garmin.SignInResult
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Garmin connection as the screens show it. */
data class GarminState(val signedIn: Boolean, val mfaPending: Boolean = false, val needsSignIn: Boolean = false)

/**
 * The app's state and actions, shared by every screen. Work runs off the main thread; failures
 * become a short message, in the phone's language, for the snackbar.
 */
class AppModel(
    private val repo: Repository,
    private val client: GarminClient,
    private val garmin: GarminService,
    private val activitySync: ActivitySync,
    private val calendar: com.dlaczny.runningrhythms.GarminCalendar,
    /** Version of the app, written into backups. */
    private val appVersion: String,
    private val scope: CoroutineScope,
) {
    val plan: StateFlow<Plan?> = repo.observePlan().stateIn(scope, SharingStarted.Eagerly, null)
    val activities: StateFlow<List<Activity>> = repo.observeActivities().stateIn(scope, SharingStarted.Eagerly, emptyList())

    private val _loaded = MutableStateFlow(false)
    /** False until the database has been read once, so the start screen doesn't flash "no plan". */
    val loaded: StateFlow<Boolean> = _loaded.asStateFlow()

    private val _welcomeDone = MutableStateFlow(true)
    /** False on a first start with no plan, until the welcome screens are finished or skipped. */
    val welcomeDone: StateFlow<Boolean> = _welcomeDone.asStateFlow()

    private val _garmin = MutableStateFlow(GarminState(false))
    val garminState: StateFlow<GarminState> = _garmin.asStateFlow()

    private val _busy = MutableStateFlow<String?>(null)
    /** What is running right now, for a progress line; null when idle. */
    val busy: StateFlow<String?> = _busy.asStateFlow()

    private val _lastSync = MutableStateFlow<String?>(null)
    /** When runs were last pulled from Garmin, as an ISO instant. */
    val lastSync: StateFlow<String?> = _lastSync.asStateFlow()

    /** The runner's races, past and future. The plan is rebuilt from them on request. */
    val races: StateFlow<List<Race>> = repo.racesFlow.map { it.orEmpty() }.stateIn(scope, SharingStarted.Eagerly, emptyList())

    private val _athlete = MutableStateFlow<Athlete?>(null)
    /** What the Garmin account says about the runner: predictions, VO2max, records, heart rate. */
    val athlete: StateFlow<Athlete?> = _athlete.asStateFlow()
    val shoes: StateFlow<com.dlaczny.runningrhythms.domain.ShoeData> = repo.shoesFlow.map { it ?: com.dlaczny.runningrhythms.domain.ShoeData() }.stateIn(scope, SharingStarted.Eagerly, com.dlaczny.runningrhythms.domain.ShoeData())
    private val athleteReader = GarminAthlete(client)
    private val replanner = com.dlaczny.runningrhythms.Replanner(repo, calendar)
    private val paceOffers = com.dlaczny.runningrhythms.PaceOffers(repo, replanner)

    private val _insights = MutableStateFlow(com.dlaczny.runningrhythms.domain.InsightsState())
    /** What Pace Insights remembers (where monitoring restarted, decisions made). */
    val insights: StateFlow<com.dlaczny.runningrhythms.domain.InsightsState> = _insights.asStateFlow()

    private val _notifications = MutableStateFlow(com.dlaczny.runningrhythms.domain.NotificationSettings())
    /** When the phone reminds about today's workout and the weekly plan check. */
    val notifications: StateFlow<com.dlaczny.runningrhythms.domain.NotificationSettings> = _notifications.asStateFlow()

    fun setNotifications(s: com.dlaczny.runningrhythms.domain.NotificationSettings) {
        if (s.problem() != null) return
        _notifications.value = s
        scope.launch(Dispatchers.IO) { repo.saveNotificationSettings(s) }
    }

    /** Reads the settings again: the AI may have changed them since the app started. */
    fun reloadNotifications() { scope.launch { _notifications.value = withContext(Dispatchers.IO) { repo.notificationSettings() } } }

    private val _message = MutableStateFlow<String?>(null)
    val message: StateFlow<String?> = _message.asStateFlow()

    init {
        scope.launch {
            withContext(Dispatchers.IO) {
                val existing = repo.plan()
                _lastSync.value = repo.lastSyncAt(); _athlete.value = repo.athlete(); _insights.value = repo.insightsState(); loadRaces(); _notifications.value = repo.notificationSettings(); _watch.value = repo.watchSettings(); repo.loadShoes()
                // Someone who already has a plan (an update of an older install) never sees the welcome screens.
                if (existing != null && !repo.onboardingDone()) repo.setOnboardingDone(true)
                _welcomeDone.value = existing != null || repo.onboardingDone()
            }
            _loaded.value = true
            refreshGarmin()
        }
    }

    fun clearMessage() { _message.value = null }

    /** The welcome screens were finished or skipped: they do not come back. */
    fun finishWelcome() {
        _welcomeDone.value = true
        scope.launch(Dispatchers.IO) { repo.setOnboardingDone(true) }
    }

    private suspend fun refreshGarmin() {
        _garmin.value = withContext(Dispatchers.IO) {
            val signedIn = client.signedIn
            var link = repo.garminLink()
            if (signedIn && link != GarminSignInState.ON) { repo.setGarminLink(GarminSignInState.ON); link = GarminSignInState.ON; repo.onPlanChanged?.invoke() }
            GarminState(signedIn, client.mfaPending, GarminSignInState.needsSignIn(link, signedIn, repo.lastSyncAt()))
        }
    }

    /** What the last check for a newer release found; null before the first check. */
    private val _update = MutableStateFlow<UpdateResult?>(null)
    val update: StateFlow<UpdateResult?> = _update.asStateFlow()

    /** Asks GitHub for a newer release. Without [manual] it runs at most once a day and says nothing on failure. */
    fun checkForUpdate(currentVersion: String, manual: Boolean = false) {
        scope.launch {
            val result = withContext(Dispatchers.IO) {
                if (!manual) {
                    val last = repo.updateCheckedAt()?.let { runCatching { java.time.Instant.parse(it) }.getOrNull() }
                    if (last != null && java.time.Duration.between(last, java.time.Instant.now()).toHours() < 24) return@withContext null
                }
                UpdateChecker.check(currentVersion).also {
                    if (it !is UpdateResult.Unavailable || it.reason == UpdateResult.Reason.NOT_FOUND) repo.setUpdateCheckedAt(java.time.Instant.now().toString())
                }
            } ?: return@launch
            if (manual || result is UpdateResult.Available) _update.value = result
            if (manual) _message.value = when (result) {
                is UpdateResult.UpToDate -> Txt.s(R.string.upd_up_to_date)
                is UpdateResult.Available -> Txt.s(R.string.upd_available, result.release.version)
                is UpdateResult.Unavailable -> Txt.s(if (result.reason == UpdateResult.Reason.NOT_FOUND) R.string.upd_not_found else R.string.upd_failed)
            }
        }
    }

    /** Runs [work] off the main thread with a progress label and turns failures into a message. */
    private fun run(label: String, work: suspend () -> String?) {
        if (_busy.value != null) return
        scope.launch {
            _busy.value = label
            try {
                withContext(Dispatchers.IO) { work() }?.let { _message.value = it }
            } catch (e: Exception) {
                _message.value = describe(e)
            } finally {
                _busy.value = null
                refreshGarmin()
            }
        }
    }

    private fun describe(e: Exception): String = when (e) {
        is GarminRateLimited -> Txt.s(R.string.err_rate_limited, e.retryAfterSec?.let { Txt.s(R.string.err_minutes, (it + 59) / 60) } ?: Txt.s(R.string.err_few_minutes))
        is GarminSignInExpired -> Txt.s(R.string.err_sign_in_expired)
        is GarminSignInRequired -> Txt.s(R.string.err_sign_in_again)
        is GarminAuthException -> Txt.s(R.string.err_auth, e.message ?: "")
        is GarminException -> Txt.s(R.string.err_garmin, e.message ?: "")
        is com.dlaczny.runningrhythms.data.BackupException -> Txt.s(if (e.reason == com.dlaczny.runningrhythms.data.BackupException.Reason.TOO_NEW) R.string.bak_too_new else R.string.bak_not_backup)
        is IllegalArgumentException -> e.message ?: Txt.s(R.string.err_invalid_data)
        else -> Txt.s(R.string.err_generic, e.message ?: e.javaClass.simpleName)
    }

    // ---------- plan ----------

    /** Builds a new plan from the wizard. Workouts the old plan put on the Garmin calendar are removed first. */
    fun createPlan(profile: Profile, raceList: List<Race> = profile.races, onDone: () -> Unit) = run(Txt.s(R.string.busy_creating_plan)) {
        val withPaces = profile.copy(
            paceState = profile.paceState ?: PaceStates.fromRecentRace(profile.recentRace),
            // The wizard does not ask about strength & mobility, so a new plan keeps the old choice.
            support = profile.support ?: repo.plan()?.profile?.support,
        )
        val plan = Generator.generatePlan(withPaces, GenerateOptions(lang = currentLang()))
        val matched = plan.copy(workouts = Matching.matchActivities(plan.workouts, repo.activities()))
        repo.savePlan(matched, summary = Txt.s(R.string.log_new_plan), alwaysLog = repo.plan() != null)
        repo.setOnboardingDone(true)
        _welcomeDone.value = true
        // The wizard's races (including ones too far away for this plan) replace the upcoming ones in the race list; past races stay.
        setRaces(repo.racesFlow.value.orEmpty().filter { it.date < Dates.today() && raceList.none { r -> r.id == it.id } } + raceList)
        withContext(Dispatchers.Main) { onDone() }
        Txt.s(R.string.plan_ready, plan.weeks.size, plan.workouts.size) + watchNote()
    }

    /** Updates the Garmin calendar right after a change and says so; empty when there was nothing to update. */
    private suspend fun watchNote(): String {
        if (!calendar.pending()) return ""
        val r = calendar.update()
        return " " + Txt.s(if (r.error != null) R.string.watch_later else R.string.msg_updated_garmin)
    }

    /** The newest log entries, for "cofnij" under a workout that was just replaced. */
    val recentChanges: StateFlow<List<com.dlaczny.runningrhythms.data.LoggedChange>> =
        repo.observeChanges(3).stateIn(scope, SharingStarted.Eagerly, emptyList())

    /**
     * Replaces [w] with one of its alternatives ([altId] from [Alternatives.options]) for the same day.
     * Logged, so [undoSwap] can bring the old workout back. A workout on the Garmin calendar is sent again.
     */
    fun swapWorkout(w: Workout, altId: String) = run(Txt.s(R.string.busy_swapping)) {
        val plan = repo.plan() ?: return@run null
        val cur = plan.workouts.firstOrNull { it.id == w.id } ?: return@run Txt.s(R.string.msg_workout_gone)
        if (cur.completedActivityId != null || cur.date < Dates.today()) return@run Txt.s(R.string.msg_workout_locked)
        val alt = Alternatives.find(cur, plan.paces, altId, plan.profile.longRunDay, currentLang()) ?: return@run Txt.s(R.string.msg_alt_gone)
        val next = alt.workout.copy(manual = true)
        repo.saveWorkouts(
            listOf(next), ChangeAuthor.USER,
            Txt.s(R.string.log_swap, cur.date, cur.title, next.title, alt.label), alwaysLog = true,
        )
        Txt.s(R.string.msg_swapped, next.title) + watchNote()
    }

    /** Undoes the log entry [changeId] and every later one. */
    fun undoChange(changeId: Long) = run(Txt.s(R.string.busy_undoing)) {
        repo.undo(changeId)
        Txt.s(R.string.msg_restored) + watchNote()
    }

    /** The change log, newest first. */
    fun changeLog(): kotlinx.coroutines.flow.Flow<List<com.dlaczny.runningrhythms.data.LoggedChange>> = repo.observeChanges(100)

    /** Not feeling well: eases the coming workouts and rebuilds gradually (see [com.dlaczny.runningrhythms.domain.Recovery]). */
    fun reportIllness(severity: Int) = run(Txt.s(R.string.busy_saving)) {
        val plan = repo.plan() ?: return@run null
        val today = Dates.today()
        val period = com.dlaczny.runningrhythms.domain.RecoveryPeriod(java.util.UUID.randomUUID().toString(), today, severity, com.dlaczny.runningrhythms.domain.Recovery.defaultSickDays(severity))
        val r = com.dlaczny.runningrhythms.domain.Recovery.start(plan, period, today, currentLang())
        repo.savePlan(r.plan, ChangeAuthor.USER, Txt.s(R.string.log_illness, severity), alwaysLog = true)
        Txt.s(R.string.msg_illness_set, r.changed) + watchNote()
    }

    /** Adds ([remove] false) or removes a time off period and rebuilds the plan from today, like the AI's settings change. */
    fun changeTimeOff(item: com.dlaczny.runningrhythms.domain.TimeOff, remove: Boolean) = run(Txt.s(R.string.busy_saving)) {
        val profile = repo.plan()?.profile ?: return@run null
        val list = profile.timeOff.orEmpty().filter { it.id != item.id } + (if (remove) emptyList() else listOf(item))
        replanner.regenerate(ChangeAuthor.USER, Txt.s(R.string.log_time_off, item.from, item.to), profile.copy(timeOff = list.sortedBy { it.from }.ifEmpty { null }))
    }

    fun endIllness(id: String) = run(Txt.s(R.string.busy_saving)) {
        val plan = repo.plan() ?: return@run null
        repo.savePlan(com.dlaczny.runningrhythms.domain.Recovery.end(plan, id, Dates.today()), ChangeAuthor.USER, Txt.s(R.string.log_illness_end), alwaysLog = true)
        Txt.s(R.string.msg_illness_ended) + watchNote()
    }

    private val supportLock = kotlinx.coroutines.sync.Mutex()

    /**
     * Saves the strength & mobility settings and lays out the sessions from today again; runs stay as they
     * are. Quick taps queue up, so none is lost.
     */
    fun setSupport(settings: SupportSettings) {
        scope.launch(Dispatchers.IO) {
            supportLock.withLock {
                try {
                    val plan = repo.plan() ?: return@withLock
                    val profile = plan.profile.copy(support = settings)
                    val today = Dates.today()
                    val sessions = Strength.build(profile, plan.weeks, plan.workouts, currentLang(), { java.util.UUID.randomUUID().toString() }, today)
                    repo.savePlan(plan.copy(profile = profile, supportSessions = Strength.merge(plan, sessions, today)))
                } catch (e: Exception) {
                    _message.value = describe(e)
                }
            }
        }
    }

    private suspend fun editSession(id: String, change: (SupportSession) -> SupportSession) {
        val plan = repo.plan() ?: return
        repo.savePlan(plan.copy(supportSessions = plan.supportSessions.orEmpty().map { if (it.id == id) change(it) else it }))
    }

    fun toggleSupportDone(id: String) = run(Txt.s(R.string.busy_saving)) {
        editSession(id) { it.copy(done = !it.done) }
        null
    }

    /** Puts [exerciseId] in place of the exercise at [index]; a replan then keeps the session. */
    fun swapExercise(id: String, index: Int, exerciseId: String) = run(Txt.s(R.string.busy_saving)) {
        val def = Exercises.find(exerciseId) ?: return@run null
        editSession(id) { s ->
            s.copy(exercises = s.exercises.mapIndexed { i, e -> if (i == index) Exercise(def.name(currentLang()), def.dose(currentLang()), def.id) else e }, manual = true)
        }
        null
    }

    fun setSkipped(w: Workout, skipped: Boolean) = run(Txt.s(R.string.busy_saving)) {
        repo.saveWorkouts(listOf(w.copy(skipped = if (skipped) "skipped" else null)))
        watchNote().trim().ifEmpty { null }
    }

    /** Saves the runner's note on a workout; blank clears it. */
    fun setNote(w: Workout, text: String) = run(Txt.s(R.string.busy_saving)) {
        repo.saveWorkouts(listOf(w.copy(note = text.trim().take(1000).ifEmpty { null })))
        null
    }

    /** The plan as PDF bytes, from [from] (default: the whole plan). */
    suspend fun planPdf(from: String? = null): ByteArray? = withContext(Dispatchers.Default) {
        val p = plan.value ?: return@withContext null
        com.dlaczny.runningrhythms.pdf.PlanPdf.render(com.dlaczny.runningrhythms.domain.PlanDocument.build(p, currentLang(), from))
    }

    // ---------- Garmin ----------

    fun signIn(email: String, password: CharArray) = run(Txt.s(R.string.busy_signing_in)) {
        try {
            when (client.signIn(email.trim(), password)) {
                SignInResult.SIGNED_IN -> Txt.s(R.string.msg_signed_in)
                SignInResult.MFA_REQUIRED -> Txt.s(R.string.msg_mfa)
            }
        } finally {
            password.fill(' ')
        }
    }

    fun submitMfa(code: String) = run(Txt.s(R.string.busy_checking_code)) {
        client.submitMfa(code)
        Txt.s(R.string.msg_signed_in)
    }

    fun signOut() = run(Txt.s(R.string.busy_signing_out)) {
        client.signOut()
        repo.setGarminLink(GarminSignInState.OFF)
        Txt.s(R.string.msg_signed_out)
    }

    /**
     * The app came to the front: downloads runs quietly, at most once an hour. Buttons stay usable meanwhile;
     * saving waits until nothing else is changing the plan. Only newly linked workouts are announced, failures are not.
     */
    fun autoSync() {
        scope.launch {
            val result = withContext(Dispatchers.IO) {
                if (!client.signedIn) return@withContext null
                (activitySync.syncIfDue { _busy.first { it == null } } as? SyncOutcome.Synced)?.result?.also {
                    runCatching { athleteReader.fetch() }.getOrNull()?.let { repo.saveAthlete(it); _athlete.value = it }
                }
            }
            _lastSync.value = withContext(Dispatchers.IO) { repo.lastSyncAt() }
            if (result != null && result.linked > 0) _message.value = result.message
            refreshGarmin()
        }
    }

    /** Downloads the last six months of runs and links them to planned workouts. */
    fun syncRuns() = run(Txt.s(R.string.busy_syncing)) {
        val result = activitySync.sync()
        runCatching { athleteReader.fetch() }.getOrNull()?.let { repo.saveAthlete(it); _athlete.value = it }
        _lastSync.value = java.time.Instant.now().toString()
        result.message
    }

        /**
     * Pulls the last six months of runs and what the Garmin account says about the runner, and hands
     * both to [onResult] for the wizard to fill in current fitness.
     */
    fun estimateFitness(onResult: (FitnessEstimate, Athlete) -> Unit) = run(Txt.s(R.string.busy_fitness)) {
        val runs = garmin.runsSince(Dates.addDays(Dates.today(), -183))
        val known = repo.activities().associateBy { it.id }
        repo.saveActivities(runs.map { r -> r.copy(laps = known[r.id]?.laps.orEmpty()) })
        val est = Fitness.estimate(runs, Dates.today())
        val a = athleteReader.fetch()
        repo.saveAthlete(a)
        _athlete.value = a
        withContext(Dispatchers.Main) { onResult(est, a) }
        if (est.best == null && a.predictions.isEmpty()) Txt.s(R.string.msg_no_runs) else null
    }

    /** Fetches heart rate zones, VO2max, predictions and records from the Garmin account. */
    fun refreshAthlete() = run(Txt.s(R.string.busy_athlete)) {
        val a = athleteReader.fetch()
        repo.saveAthlete(a)
        _athlete.value = a
        if (a.heartRate == null) Txt.s(R.string.msg_no_hr_zones) else Txt.s(R.string.msg_garmin_data)
    }

    /**
     * Moves [w] to [date]. A workout already on that day takes [w]'s old day, so the two swap.
     * Workouts on the Garmin calendar are sent again for their new day.
     */
    fun moveWorkout(w: Workout, date: String) = run(Txt.s(R.string.busy_moving)) {
        if (date == w.date) return@run null
        val plan = repo.plan() ?: return@run null
        val other = plan.workouts.firstOrNull { it.date == date && it.id != w.id && it.completedActivityId == null }
        val moved = listOfNotNull(w.movedTo(date), other?.movedTo(w.date))
        repo.saveWorkouts(moved, summary = Txt.s(R.string.log_move, w.title, w.date, date), alwaysLog = true)
        (if (other != null) Txt.s(R.string.msg_swapped_with, other.title) else Txt.s(R.string.msg_moved_to, fmtDate(date))) + watchNote()
    }

    fun push(w: Workout) = run(Txt.s(R.string.busy_pushing)) {
        calendar.push(w.id)
        Txt.s(R.string.msg_pushed, fmtDate(w.date))
    }

    fun removeFromGarmin(w: Workout) = run(Txt.s(R.string.busy_removing)) {
        calendar.remove(w.id)
        Txt.s(R.string.msg_removed)
    }

    /** Sends every workout of the next [days] days that is not on the Garmin calendar yet or changed since it was sent. */
    fun pushUpcoming(days: Int = 7) = run(Txt.s(R.string.busy_pushing_upcoming)) {
        if (repo.plan() == null) return@run Txt.s(R.string.replan_need_plan)
        val r = calendar.update(sendUntil = Dates.addDays(Dates.today(), days - 1))
        r.error?.let { throw it }
        if (r.sent == 0) Txt.s(R.string.msg_all_pushed, days) else Txt.n(R.plurals.msg_pushed_n, r.sent, r.sent)
    }

    private val _watch = MutableStateFlow(com.dlaczny.runningrhythms.domain.WatchSettings())
    /** Whether the coming days go to the watch by themselves. */
    val watch: StateFlow<com.dlaczny.runningrhythms.domain.WatchSettings> = _watch.asStateFlow()

    /** Reads the setting again: the AI may have changed it. */
    fun reloadWatch() { scope.launch { _watch.value = withContext(Dispatchers.IO) { repo.watchSettings() } } }

    fun setAutoSend(on: Boolean) {
        _watch.value = _watch.value.copy(autoSend = on)
        scope.launch(Dispatchers.IO) { repo.saveWatchSettings(_watch.value) }
    }

    // ---------- backup file ----------

    /** Writes everything the app knows to [out]; the file is the one the runner picked. */
    fun exportBackup(out: () -> java.io.OutputStream?) = run(Txt.s(R.string.busy_saving)) {
        val text = com.dlaczny.runningrhythms.data.BackupFormat.encode(repo.exportBackup(appVersion))
        (out() ?: throw java.io.IOException(Txt.s(R.string.bak_cannot_open))).use { it.write(text.toByteArray()) }
        Txt.s(R.string.bak_saved)
    }

    private val _backup = MutableStateFlow<com.dlaczny.runningrhythms.data.Backup?>(null)
    /** A backup that was read and waits for the runner's yes. */
    val backup: StateFlow<com.dlaczny.runningrhythms.data.Backup?> = _backup.asStateFlow()

    fun readBackup(input: () -> java.io.InputStream?) = run(Txt.s(R.string.bak_reading)) {
        val text = (input() ?: throw java.io.IOException(Txt.s(R.string.bak_cannot_open))).use { it.readBytes().decodeToString() }
        _backup.value = com.dlaczny.runningrhythms.data.BackupFormat.decode(text)
        null
    }

    fun dismissBackup() { _backup.value = null }

    fun restoreBackup() {
        val b = _backup.value ?: return
        _backup.value = null
        run(Txt.s(R.string.busy_saving)) {
            repo.importBackup(b, ChangeAuthor.USER, Txt.s(R.string.log_backup, fmtDate(b.createdAt.take(10))))
            _athlete.value = repo.athlete(); _insights.value = repo.insightsState(); _notifications.value = repo.notificationSettings(); _watch.value = repo.watchSettings()
            Txt.s(R.string.bak_restored)
        }
    }

    // ---------- races ----------

    /**
     * True when the race list no longer matches the races the plan was built for, so the plan
     * must be regenerated.
     */
    val planOutdated: StateFlow<Boolean> = combine(plan, races) { p, list ->
        p != null && Replan.races(p, list, Dates.today()).first.toSet() != p.profile.races.toSet()
    }.stateIn(scope, SharingStarted.Eagerly, false)

    /** True when the app has newer training rules than the plan was made with; regenerating is offered, not required. */
    val newRules: StateFlow<Boolean> = plan.map { it?.hasOldRules == true }.stateIn(scope, SharingStarted.Eagerly, false)

    /** Keeps the plan as it is and stops offering the new training rules for it. The next regeneration uses them anyway. */
    fun keepOldRules() = run(Txt.s(R.string.busy_saving)) {
        repo.plan()?.let { repo.savePlan(it.copy(rules = Generator.RULES), ChangeAuthor.USER, Txt.s(R.string.log_rules_kept), alwaysLog = true) }
        null
    }

    private suspend fun loadRaces() {
        if (repo.loadRaces() == null) repo.plan()?.profile?.races?.takeIf { it.isNotEmpty() }?.let { repo.saveRaces(it) }
    }

    private suspend fun setRaces(list: List<Race>) = repo.saveRaces(list)

    fun saveRace(r: Race) = run(Txt.s(R.string.busy_saving_race)) {
        setRaces(repo.racesFlow.value.orEmpty().filter { it.id != r.id } + r)
        null
    }

    /** Shoe edits made by the runner by hand; they are not logged. The AI's go through the host server and are. */
    fun saveShoe(shoe: com.dlaczny.runningrhythms.domain.Shoe) = editShoes { d ->
        d.copy(shoes = if (d.shoes.any { it.id == shoe.id }) d.shoes.map { if (it.id == shoe.id) shoe else it } else d.shoes + shoe)
    }

    fun deleteShoe(id: String) = editShoes { it.without(id) }

    /** Records which shoe a run was done in; a null [shoeId] clears it. */
    fun setRunShoe(activityId: Long, shoeId: String?) = editShoes { d ->
        d.copy(runShoes = if (shoeId == null) d.runShoes - activityId.toString() else d.runShoes + (activityId.toString() to shoeId))
    }

    private fun editShoes(change: (com.dlaczny.runningrhythms.domain.ShoeData) -> com.dlaczny.runningrhythms.domain.ShoeData) {
        scope.launch(Dispatchers.IO) { repo.saveShoes(change(repo.shoes())) }
    }

    fun deleteRace(id: String) = run(Txt.s(R.string.busy_deleting_race)) {
        setRaces(repo.racesFlow.value.orEmpty().filter { it.id != id })
        null
    }

    /**
     * Rebuilds the plan from today for the current race list. Past days stay; workouts already on
     * the Garmin calendar are replaced by the new ones for the same days.
     */
    fun regenerate(keepManual: Boolean = true) = run(Txt.s(R.string.busy_replanning)) {
        replanner.regenerate(ChangeAuthor.USER, Txt.s(R.string.log_plan_regenerated), null, keepManual)
    }

    /** Rebuilds the plan from today as if [weeklyKm] a week were the current volume (the weekly check's offer). */
    fun acceptPaceOffer(offer: com.dlaczny.runningrhythms.domain.PaceOffer) = run(Txt.s(R.string.busy_replanning)) {
        val text = paceOffers.accept(offer, ChangeAuthor.INSIGHTS, Txt.s(R.string.log_pace_accepted, offer.distance.label, Durations.formatDuration(offer.currentTimeSec), Durations.formatDuration(offer.proposedTimeSec)))
        _insights.value = repo.insightsState()
        text
    }

    /** A recent race or time trial that showed better fitness than the plan expects. */
    val raceOffer: StateFlow<com.dlaczny.runningrhythms.domain.RaceOffer?> = combine(plan, activities, _insights, races) { p, runs, state, list ->
        val today = Dates.today()
        if (p == null || list.none { it.date >= today }) null else com.dlaczny.runningrhythms.domain.RaceResults.offer(p, runs, state, today, currentLang())
    }.stateIn(scope, SharingStarted.Eagerly, null)

    fun acceptRaceOffer(offer: com.dlaczny.runningrhythms.domain.RaceOffer) = run(Txt.s(R.string.busy_replanning)) {
        val text = paceOffers.accept(offer, ChangeAuthor.USER, Txt.s(R.string.log_race_accepted, offer.title))
        _insights.value = repo.insightsState()
        text
    }

    fun declineRaceOffer(offer: com.dlaczny.runningrhythms.domain.RaceOffer) = run(Txt.s(R.string.busy_saving)) {
        paceOffers.decline(offer, ChangeAuthor.USER)
        _insights.value = repo.insightsState()
        null
    }

    fun declinePaceOffer(offer: com.dlaczny.runningrhythms.domain.PaceOffer, reason: String) = run(Txt.s(R.string.busy_saving)) {
        paceOffers.decline(offer, ChangeAuthor.USER, reason)
        _insights.value = repo.insightsState()
        null
    }

    fun regenerateFromActual(weeklyKm: Double) = run(Txt.s(R.string.busy_replanning)) {
        replanner.regenerate(ChangeAuthor.USER, Txt.s(R.string.log_plan_from_actual, weeklyKm), null, true, fromActualKm = weeklyKm)
    }

    /** Upcoming workouts swapped or edited by hand: a replan asks before it overwrites them. */
    val manualChanges: StateFlow<List<Workout>> = plan.map { Replan.manualChanges(it, Dates.today()) }
        .stateIn(scope, SharingStarted.Eagerly, emptyList())
}
