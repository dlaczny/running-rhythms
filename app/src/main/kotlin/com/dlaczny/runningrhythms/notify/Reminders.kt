package com.dlaczny.runningrhythms.notify

import android.app.AlarmManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.dlaczny.runningrhythms.MainActivity
import com.dlaczny.runningrhythms.R
import com.dlaczny.runningrhythms.RrApp
import com.dlaczny.runningrhythms.SyncOutcome
import com.dlaczny.runningrhythms.Txt
import com.dlaczny.runningrhythms.currentLang
import com.dlaczny.runningrhythms.domain.Dates
import com.dlaczny.runningrhythms.domain.NotificationSettings
import com.dlaczny.runningrhythms.domain.Notifications
import com.dlaczny.runningrhythms.domain.PlanChecks
import com.dlaczny.runningrhythms.ui.fmtKm
import com.dlaczny.runningrhythms.ui.mainPace
import java.time.LocalDateTime
import java.time.ZoneId
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

/**
 * Local reminders: today's workout every morning and the weekly plan check. Scheduled with
 * inexact alarms (no special permission, may drift a few minutes in doze); each alarm fires
 * once, posts its notification and sets the next one.
 */
object Reminders {
    const val ACTION_WORKOUT = "com.dlaczny.runningrhythms.REMIND_WORKOUT"
    const val ACTION_WEEKLY = "com.dlaczny.runningrhythms.REMIND_WEEKLY"
    private const val CH_WORKOUT = "workout"
    private const val CH_WEEKLY = "weekly"
    private const val ID_WORKOUT = 1
    private const val ID_WEEKLY = 2

    /** Sets (or cancels) both alarms from [s]. Safe to call any time. */
    fun schedule(context: Context, s: NotificationSettings) {
        val app = context.applicationContext
        val am = app.getSystemService(AlarmManager::class.java) ?: return
        val now = LocalDateTime.now()
        set(app, am, ACTION_WORKOUT, ID_WORKOUT, Notifications.nextWorkout(s, now))
        set(app, am, ACTION_WEEKLY, ID_WEEKLY, Notifications.nextWeekly(s, now))
    }

    private fun set(app: Context, am: AlarmManager, action: String, code: Int, at: LocalDateTime?) {
        val pi = PendingIntent.getBroadcast(app, code, Intent(app, ReminderReceiver::class.java).setAction(action), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        if (at == null) { am.cancel(pi); return }
        am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at.atZone(ZoneId.systemDefault()).toInstant().toEpochMilli(), pi)
    }

    /** Whether Android will show our notifications (the runner can switch them off in system settings). */
    fun allowed(context: Context): Boolean =
        context.getSystemService(NotificationManager::class.java)?.areNotificationsEnabled() ?: true

    private fun channel(app: Context, id: String, name: String) {
        app.getSystemService(NotificationManager::class.java)?.createNotificationChannel(NotificationChannel(id, name, NotificationManager.IMPORTANCE_DEFAULT))
    }

    private fun post(app: Context, channelId: String, notifId: Int, title: String, text: String) {
        val nm = app.getSystemService(NotificationManager::class.java) ?: return
        if (!nm.areNotificationsEnabled()) return
        val open = PendingIntent.getActivity(app, notifId, Intent(app, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val n = android.app.Notification.Builder(app, channelId)
            .setSmallIcon(R.drawable.ic_notification).setContentTitle(title).setContentText(text)
            .setStyle(android.app.Notification.BigTextStyle().bigText(text))
            .setContentIntent(open).setAutoCancel(true).build()
        nm.notify(notifId, n)
    }

    /** Handles a fired alarm: posts what is due (if anything) and sets the next alarm. */
    suspend fun fire(app: Context, action: String?) {
        val repo = (app as RrApp).repository
        val today = Dates.today()
        when (action) {
            ACTION_WORKOUT -> {
                channel(app, CH_WORKOUT, Txt.s(R.string.notif_channel_workout))
                val plan = repo.plan()
                val w = plan?.let { Notifications.todaysOpenWorkout(it, today) }
                if (w != null) {
                    val sub = listOfNotNull(fmtKm(w.plannedKm), mainPace(w)).joinToString(" · ")
                    post(app, CH_WORKOUT, ID_WORKOUT, Txt.s(R.string.notif_workout_title, w.title), sub.ifBlank { w.title })
                }
            }
            ACTION_WEEKLY -> {
                val stale = app.syncInBackground() is SyncOutcome.Failed
                channel(app, CH_WEEKLY, Txt.s(R.string.notif_channel_weekly))
                val plan = repo.plan()
                if (plan != null) {
                    val check = PlanChecks.check(plan, repo.activities(), today, currentLang())
                    // Too few finished weeks: nothing to say yet, so no notification.
                    if (check.status != "not_enough_data") {
                        val head = when (check.status) { "behind" -> R.string.pc_behind; "ahead" -> R.string.pc_ahead; else -> R.string.pc_on_track }
                        post(app, CH_WEEKLY, ID_WEEKLY, Txt.s(R.string.notif_weekly_title, Txt.s(head)), if (stale) check.text + "\n" + Txt.s(R.string.notif_weekly_stale) else check.text)
                    }
                }
            }
        }
        schedule(app, repo.notificationSettings())
    }
}

/** Receives the alarms, and the events after which they must be set again (reboot, update, clock or time zone change). */
class ReminderReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val app = context.applicationContext
        val pending = goAsync()
        CoroutineScope(Dispatchers.Default).launch {
            try {
                when (intent.action) {
                    Reminders.ACTION_WORKOUT, Reminders.ACTION_WEEKLY -> Reminders.fire(app, intent.action)
                    else -> Reminders.schedule(app, (app as RrApp).repository.notificationSettings())
                }
            } catch (_: Exception) {
            } finally { pending.finish() }
        }
    }
}
