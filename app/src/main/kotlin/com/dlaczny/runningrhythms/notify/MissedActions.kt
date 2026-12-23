package com.dlaczny.runningrhythms.notify

import android.app.Notification
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.net.Uri
import com.dlaczny.runningrhythms.R
import com.dlaczny.runningrhythms.RrApp
import com.dlaczny.runningrhythms.Txt
import com.dlaczny.runningrhythms.domain.Dates
import com.dlaczny.runningrhythms.ui.fmtDayDot

/** The buttons under a missed-workout notification: move it, skip it, and undo either. */
object MissedActions {
    const val MOVE = "com.dlaczny.runningrhythms.MISSED_MOVE"
    const val SKIP = "com.dlaczny.runningrhythms.MISSED_SKIP"
    const val UNDO = "com.dlaczny.runningrhythms.MISSED_UNDO"
    val ALL = setOf(MOVE, SKIP, UNDO)

    /** A button that does [action] with the workout; [date] is the new day for MOVE and the original day otherwise. */
    fun button(app: Context, action: String, workoutId: String, date: String, label: String): Notification.Action {
        // Id and date go into the data, so buttons for different workouts stay different intents.
        val intent = Intent(app, ReminderReceiver::class.java).setAction(action).setData(Uri.Builder().scheme("rr").authority("missed").appendPath(workoutId).appendPath(date).build())
        val pi = PendingIntent.getBroadcast(app, 0, intent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        return Notification.Action.Builder(null, label, pi).build()
    }

    suspend fun handle(app: RrApp, intent: Intent) {
        val (id, date) = intent.data?.pathSegments?.takeIf { it.size == 2 } ?: return
        val repo = app.repository
        val plan = repo.plan() ?: return
        val w = plan.workouts.firstOrNull { it.id == id }
        // The plan may have changed since the notification: then its buttons no longer apply.
        val stale = w == null || w.completedActivityId != null || when (intent.action) {
            MOVE -> w.skipped != null || date < Dates.today() || w.date >= Dates.today() || plan.workouts.any { it.date == date }
            SKIP -> w.skipped != null || w.date != date
            else -> plan.workouts.any { it.date == date && it.id != id }
        }
        if (stale) { Reminders.dismissMissed(app); return }
        val undo = button(app, UNDO, id, w.date, Txt.s(R.string.common_undo))
        when (intent.action) {
            MOVE -> {
                val moved = w.copy(date = date)
                repo.saveWorkouts(listOf(moved), summary = Txt.s(R.string.log_notif_move, w.title, fmtDayDot(date)), alwaysLog = true)
                Reminders.missedHandled(app, Txt.s(R.string.notif_moved_title, fmtDayDot(date)), moved, undo)
            }
            SKIP -> {
                val skipped = w.copy(skipped = "skipped")
                repo.saveWorkouts(listOf(skipped), summary = Txt.s(R.string.log_notif_skip, w.title), alwaysLog = true)
                Reminders.missedHandled(app, Txt.s(R.string.notif_skipped_title), skipped, undo)
            }
            UNDO -> {
                repo.saveWorkouts(listOf(w.copy(date = date, skipped = null)), summary = Txt.s(R.string.log_notif_undo, w.title), alwaysLog = true)
                Reminders.dismissMissed(app)
            }
        }
        if (w.garmin != null) GarminDateWorker.enqueue(app, id)
    }
}
