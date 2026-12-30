package com.dlaczny.runningrhythms.notify

import android.app.AlarmManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.dlaczny.runningrhythms.MainActivity
import com.dlaczny.runningrhythms.R
import com.dlaczny.runningrhythms.RrApp
import com.dlaczny.runningrhythms.StravaTitle
import com.dlaczny.runningrhythms.SyncOutcome
import com.dlaczny.runningrhythms.Txt
import com.dlaczny.runningrhythms.currentLang
import com.dlaczny.runningrhythms.domain.AutoSync
import com.dlaczny.runningrhythms.domain.BestTime
import com.dlaczny.runningrhythms.domain.BestTimes
import com.dlaczny.runningrhythms.domain.Compare
import com.dlaczny.runningrhythms.domain.Dates
import com.dlaczny.runningrhythms.domain.Durations
import com.dlaczny.runningrhythms.domain.NotificationSettings
import com.dlaczny.runningrhythms.domain.Notifications
import com.dlaczny.runningrhythms.domain.PlanChecks
import com.dlaczny.runningrhythms.domain.RaceNotice
import com.dlaczny.runningrhythms.domain.Reschedule
import com.dlaczny.runningrhythms.domain.Workout
import com.dlaczny.runningrhythms.ui.fmtDayDot
import com.dlaczny.runningrhythms.ui.fmtKm
import com.dlaczny.runningrhythms.ui.fmtPaceSec
import com.dlaczny.runningrhythms.ui.mainPace
import com.dlaczny.runningrhythms.ui.raceLabel
import com.dlaczny.runningrhythms.ui.shoeForecastText
import java.time.Duration
import java.time.LocalDateTime
import java.time.ZoneId
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

/**
 * The app's notifications. Those with a fixed hour are set with inexact alarms (no special
 * permission, may drift a few minutes in doze); each alarm fires once, posts what is due and sets
 * the next one. Those that need fresh runs from Garmin go through [RunCheckWorker] and [MissedWorker].
 */
object Reminders {
    const val ACTION_WORKOUT = "com.dlaczny.runningrhythms.REMIND_WORKOUT"
    const val ACTION_WEEKLY = "com.dlaczny.runningrhythms.REMIND_WEEKLY"
    const val ACTION_TOMORROW = "com.dlaczny.runningrhythms.REMIND_TOMORROW"
    const val ACTION_MISSED = "com.dlaczny.runningrhythms.REMIND_MISSED"
    const val ACTION_RACE = "com.dlaczny.runningrhythms.REMIND_RACE"
    const val ACTION_SHOES = "com.dlaczny.runningrhythms.REMIND_SHOES"
    val ALARMS = setOf(ACTION_WORKOUT, ACTION_WEEKLY, ACTION_TOMORROW, ACTION_MISSED, ACTION_RACE, ACTION_SHOES)

    /** A kind of notification: its Android channel, its id, and the name shown in the phone's settings. */
    private enum class Kind(val channel: String, val id: Int, val label: Int) {
        WORKOUT("workout", 1, R.string.notif_channel_workout),
        WEEKLY("weekly", 2, R.string.notif_channel_weekly),
        TOMORROW("tomorrow", 3, R.string.notif_channel_tomorrow),
        MISSED("missed", 4, R.string.notif_channel_missed),
        RACE("race", 5, R.string.notif_channel_race),
        DONE("done", 6, R.string.notif_channel_done),
        GARMIN("garmin", 7, R.string.notif_channel_garmin),
        SHOES("shoes", 8, R.string.notif_channel_shoes),
    }

    /** Sets (or cancels) every alarm and the background run check from [s]. Safe to call any time. */
    fun schedule(context: Context, s: NotificationSettings) {
        val app = context.applicationContext
        val am = app.getSystemService(AlarmManager::class.java) ?: return
        val now = LocalDateTime.now()
        set(app, am, ACTION_WORKOUT, Kind.WORKOUT.id, Notifications.nextDaily(s.workoutEnabled, s.workoutTime, now))
        set(app, am, ACTION_WEEKLY, Kind.WEEKLY.id, Notifications.nextWeekly(s, now))
        set(app, am, ACTION_TOMORROW, Kind.TOMORROW.id, Notifications.nextDaily(s.eveningCheck, s.tomorrowTime, now))
        set(app, am, ACTION_MISSED, Kind.MISSED.id, Notifications.nextDaily(s.missedEnabled, s.missedTime, now))
        set(app, am, ACTION_RACE, Kind.RACE.id, Notifications.nextDaily(s.raceEnabled, s.raceTime, now))
        set(app, am, ACTION_SHOES, Kind.SHOES.id, Notifications.nextDaily(s.shoesEnabled, s.shoesTime, now))
        RunCheckWorker.schedule(app, s.doneEnabled)
    }

    private fun set(app: Context, am: AlarmManager, action: String, code: Int, at: LocalDateTime?) {
        val pi = PendingIntent.getBroadcast(app, code, Intent(app, ReminderReceiver::class.java).setAction(action), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        if (at == null) { am.cancel(pi); return }
        am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at.atZone(ZoneId.systemDefault()).toInstant().toEpochMilli(), pi)
    }

    /** Whether Android will show our notifications (the runner can switch them off in system settings). */
    fun allowed(context: Context): Boolean =
        context.getSystemService(NotificationManager::class.java)?.areNotificationsEnabled() ?: true

    /** Shows one notification. [tag] keeps several of a kind apart (one per workout or race); [open] is the screen a tap shows. */
    private fun post(app: Context, kind: Kind, title: String, text: String, open: String? = null, tag: String? = null, actions: List<Notification.Action> = emptyList()) {
        val nm = app.getSystemService(NotificationManager::class.java) ?: return
        nm.createNotificationChannel(NotificationChannel(kind.channel, Txt.s(kind.label), NotificationManager.IMPORTANCE_DEFAULT))
        if (!nm.areNotificationsEnabled()) return
        val intent = Intent(app, MainActivity::class.java)
            // The data only tells intents for different screens apart; extras alone would not.
            .setData(android.net.Uri.fromParts("rr", open ?: "home", null)).putExtra(MainActivity.EXTRA_OPEN, open)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        val pi = PendingIntent.getActivity(app, kind.id, intent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val b = Notification.Builder(app, kind.channel)
            .setSmallIcon(R.drawable.ic_notification).setContentTitle(title).setContentText(text)
            .setStyle(Notification.BigTextStyle().bigText(text))
            .setContentIntent(pi).setAutoCancel(true)
        actions.forEach { b.addAction(it) }
        nm.notify(tag, kind.id, b.build())
    }

    private fun toWorkout(w: Workout) = MainActivity.OPEN_WORKOUT + w.id

    private fun workoutLine(w: Workout) = listOfNotNull(fmtKm(w.plannedKm), mainPace(w)).joinToString(" · ")

    private fun withBestTime(w: Workout, best: BestTime?) =
        listOfNotNull(workoutLine(w), best?.let { BestTimes.text(it, currentLang()) }).filter { it.isNotBlank() }.joinToString("\n")

    /** Handles a fired alarm: posts what is due (if anything) and sets the next alarm. */
    suspend fun fire(app: RrApp, action: String?) {
        val repo = app.repository
        val s = repo.notificationSettings()
        val today = Dates.today()
        // Next alarms first: a failure below must not end the series.
        schedule(app, s)
        when (action) {
            ACTION_WORKOUT -> repo.plan()?.let { Notifications.workoutToRemind(it, today, s.raceEnabled) }?.let { w ->
                // A race has its own start time.
                val best = if (w.raceId != null) null else app.bestTimes.find(today, w.estDurationSec, s.bestTime, LocalDateTime.now().plusMinutes(BestTimes.PREPARE_MIN)).best
                post(app, Kind.WORKOUT, Txt.s(R.string.notif_workout_title, w.title), withBestTime(w, best), toWorkout(w))
            }
            ACTION_TOMORROW -> repo.plan()?.let { Notifications.workoutToRemind(it, Dates.addDays(today, 1), s.raceEnabled) }?.let { w ->
                val best = when {
                    w.raceId != null -> null
                    s.tomorrowEnabled -> app.bestTimes.find(w.date, w.estDurationSec, s.bestTime).best
                    else -> Notifications.parseTime(s.workoutTime)?.let { app.bestTimes.findEarly(w.date, w.estDurationSec, s.bestTime, it) }
                }
                // With the evening reminder off, only a run best done before the morning one is worth a message.
                if (s.tomorrowEnabled || best != null) post(app, Kind.TOMORROW, Txt.s(R.string.notif_tomorrow_title, w.title), withBestTime(w, best), toWorkout(w))
            }
            ACTION_RACE -> Notifications.raceNotices(repo.races() ?: repo.plan()?.profile?.races.orEmpty(), today).forEach { race(app, it) }
            // Only worth a download when a workout looks missed.
            ACTION_MISSED -> if (repo.plan()?.let { Notifications.missedYesterday(it, today) } != null) MissedWorker.enqueue(app)
            ACTION_WEEKLY -> weekly(app)
            ACTION_SHOES -> shoes(app, s, today)
        }
    }

    /** Tells once about each pair that has few kilometres left. */
    private suspend fun shoes(app: RrApp, s: NotificationSettings, today: String) {
        // Not marked as announced while Android would hide it.
        if (!allowed(app)) return
        val repo = app.repository
        val announced = repo.shoesAnnounced()
        val (due, now) = Notifications.shoeNotices(repo.loadShoes(), repo.activities(), repo.plan(), today, s.shoesKm, announced)
        due.forEach { n ->
            post(app, Kind.SHOES, Txt.s(R.string.notif_shoes_title, n.shoe.name),
                listOfNotNull(
                    if (n.forecast.worn) null else Txt.s(R.string.notif_shoes_left, fmtKm(kotlin.math.ceil(n.forecast.kmLeft)), fmtKm(n.shoe.retireAtKm ?: 0.0)),
                    shoeForecastText(n.forecast),
                ).joinToString(" "), MainActivity.OPEN_SHOES, tag = n.shoe.id)
        }
        if (now != announced) repo.setShoesAnnounced(now)
    }

    private suspend fun weekly(app: RrApp) {
        val stale = syncAndAnnounce(app) is SyncOutcome.Failed
        val plan = app.repository.plan() ?: return
        val check = PlanChecks.check(plan, app.repository.activities(), Dates.today(), currentLang())
        // Too few finished weeks: nothing to say yet, so no notification.
        if (check.status == "not_enough_data") return
        val head = when (check.status) { "behind" -> R.string.pc_behind; "ahead" -> R.string.pc_ahead; else -> R.string.pc_on_track }
        post(
            app, Kind.WEEKLY, Txt.s(R.string.notif_weekly_title, Txt.s(head)),
            if (stale) check.text + "\n" + Txt.s(R.string.notif_weekly_stale) else check.text, MainActivity.OPEN_PROGRESS,
        )
    }

    private fun race(app: RrApp, n: RaceNotice) {
        val title = when (n.daysLeft) { 0 -> R.string.notif_race_today; 1 -> R.string.notif_race_tomorrow; else -> R.string.notif_race_week }
        val name = n.race.name?.takeIf { it.isNotBlank() }
        val label = raceLabel(n.race.distance)
        val goal = n.race.goalTimeSec?.let {
            Txt.s(R.string.notif_race_goal, Durations.formatDuration(it), fmtPaceSec(it / (n.race.distance.metres / 1000)))
        } ?: Txt.s(R.string.notif_race_no_goal)
        post(app, Kind.RACE, Txt.s(title, name ?: label), if (name != null) "$label. $goal" else goal, MainActivity.OPEN_RACES, tag = n.race.id)
    }

    /** Garmin no longer accepts the saved sign-in. */
    suspend fun signInLost(app: RrApp) {
        if (!app.repository.notificationSettings().garminEnabled) return
        post(app, Kind.GARMIN, Txt.s(R.string.notif_garmin_title), Txt.s(R.string.notif_garmin_text), MainActivity.OPEN_GARMIN)
    }

    private fun stravaButton(app: Context, w: Workout): Notification.Action {
        val pi = PendingIntent.getActivity(app, 0, StravaTitle.intent(app, w.title, w.id, Kind.DONE.id), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        return Notification.Action.Builder(null, Txt.s(R.string.strava_button), pi).build()
    }

    /** Downloads runs with no screen open and announces the workouts they complete. */
    suspend fun syncAndAnnounce(app: RrApp, maxAge: Duration = AutoSync.INTERVAL, timeoutMs: Long = 8_000): SyncOutcome {
        val before = app.repository.plan()
        val outcome = app.syncInBackground(maxAge, timeoutMs)
        val after = app.repository.plan()
        if (before == null || after == null || outcome !is SyncOutcome.Synced) return outcome
        val s = app.repository.notificationSettings()
        if (!s.doneEnabled) return outcome
        val done = Notifications.newlyDone(before, after, Dates.today())
        val runs = if (done.isEmpty()) emptyMap() else app.repository.activities().associateBy { it.id }
        for (w in done) {
            val run = w.run(runs) ?: continue
            post(app, Kind.DONE, Txt.s(R.string.notif_done_title, w.title), Compare.compare(w, run, currentLang()).summary, toWorkout(w), tag = w.id,
                actions = if (s.stravaTitle && StravaTitle.installed(app)) listOf(stravaButton(app, w)) else emptyList())
        }
        // The reminder of a workout that is done has served its purpose.
        if (done.any { it.date == Dates.today() }) app.getSystemService(NotificationManager::class.java)?.cancel(Kind.WORKOUT.id)
        return outcome
    }

    /** Posts yesterday's missed workout, if it still has no run. Call right after a successful sync. */
    suspend fun missed(app: RrApp) {
        val today = Dates.today()
        val plan = app.repository.plan() ?: return
        val w = Notifications.missedYesterday(plan, today) ?: return
        val s = Reschedule.suggest(plan, w, today, lang = currentLang())
        val move = s.newDate?.takeIf { s.action == "move" }?.let { MissedActions.button(app, MissedActions.MOVE, w.id, it, Txt.s(R.string.notif_move_to, fmtDayDot(it))) }
        post(
            app, Kind.MISSED, Txt.s(R.string.notif_missed_title), if (w.title in s.reason) s.reason else "${w.title}. ${s.reason}", toWorkout(w),
            actions = listOfNotNull(move, MissedActions.button(app, MissedActions.SKIP, w.id, w.date, Txt.s(R.string.common_skip))),
        )
    }

    /** Replaces the missed-workout notification with what its button did, and a way back. */
    fun missedHandled(app: Context, title: String, w: Workout, undo: Notification.Action) =
        post(app, Kind.MISSED, title, w.title, toWorkout(w), actions = listOf(undo))

    fun dismissMissed(app: Context) { app.getSystemService(NotificationManager::class.java)?.cancel(Kind.MISSED.id) }
}

/** Receives the alarms, the notification buttons, and the events after which alarms must be set again (reboot, update, clock or time zone change). */
class ReminderReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val app = context.applicationContext as RrApp
        val pending = goAsync()
        CoroutineScope(Dispatchers.Default).launch {
            try {
                when (intent.action) {
                    in Reminders.ALARMS -> Reminders.fire(app, intent.action)
                    in MissedActions.ALL -> MissedActions.handle(app, intent)
                    else -> Reminders.schedule(app, app.repository.notificationSettings())
                }
            } catch (_: Exception) {
            } finally { pending.finish() }
        }
    }
}
