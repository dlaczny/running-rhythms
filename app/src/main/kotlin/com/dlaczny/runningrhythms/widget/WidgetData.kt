package com.dlaczny.runningrhythms.widget

import com.dlaczny.runningrhythms.R
import com.dlaczny.runningrhythms.Txt

import android.content.Context
import androidx.compose.ui.graphics.Color
import com.dlaczny.runningrhythms.RrApp
import com.dlaczny.runningrhythms.domain.Dates
import com.dlaczny.runningrhythms.domain.Workout
import com.dlaczny.runningrhythms.ui.DAY_SHORT
import com.dlaczny.runningrhythms.ui.fmtDot
import com.dlaczny.runningrhythms.ui.fmtKm
import com.dlaczny.runningrhythms.ui.fmtNum
import com.dlaczny.runningrhythms.ui.mainPace
import com.dlaczny.runningrhythms.ui.raceShort
import com.dlaczny.runningrhythms.ui.typeColor
import com.dlaczny.runningrhythms.ui.typeLabel
import com.dlaczny.runningrhythms.domain.WorkoutType

/** One line of the big widget: a workout in the next few days. */
data class UpcomingRow(val dow: String, val day: String, val title: String, val sub: String, val type: WorkoutType, val isToday: Boolean) {
    val color: Color get() = typeColor(type)
}

data class TodayInfo(val title: String, val sub: String, val type: WorkoutType, val status: String?, val done: Boolean)

data class CountdownInfo(val days: Int, val label: String)

/** Everything the widgets show, read from the plan as it is right now. */
data class WidgetData(
    val hasPlan: Boolean,
    val rows: List<UpcomingRow>,
    val weekDoneKm: Double,
    val weekTargetKm: Double?,
    /** Null when there is no workout today (a rest day or no plan). */
    val today: TodayInfo?,
    val countdown: CountdownInfo?,
)

private fun sub(w: Workout) = listOfNotNull(fmtKm(w.plannedKm), mainPace(w)).joinToString(" · ")

/** Reads the widgets' data. Used by every widget, so all of them show the same plan. */
suspend fun loadWidgetData(context: Context, today: String = Dates.today()): WidgetData {
    val repo = (context.applicationContext as RrApp).repository
    val plan = repo.plan() ?: return WidgetData(false, emptyList(), 0.0, null, null, null)
    val activities = repo.activities()
    val races = repo.races() ?: plan.profile.races

    val open = plan.workouts.filter { it.skipped == null }
    val rows = open.filter { it.date >= today && it.completedActivityId == null }.sortedBy { it.date }.take(3).map { w ->
        UpcomingRow(
            dow = if (w.date == today) Txt.s(R.string.widget_dow_today) else DAY_SHORT[Dates.weekday(w.date)].replaceFirstChar { it.uppercase() },
            day = Dates.parse(w.date).dayOfMonth.toString(),
            title = w.title, sub = sub(w), type = w.type, isToday = w.date == today,
        )
    }

    val monday = Dates.mondayOf(today)
    val week = plan.weeks.firstOrNull { it.start == monday }
    val doneKm = activities.filter { Dates.mondayOf(it.date) == monday }.sumOf { it.distanceM } / 1000

    val todays = open.filter { it.date == today }
    val tw = todays.firstOrNull { it.completedActivityId == null } ?: todays.firstOrNull()
    val todayInfo = tw?.let {
        val done = it.completedActivityId != null
        TodayInfo(it.title, sub(it), it.type, if (done) Txt.s(R.string.widget_status_done) else if (it.garmin != null) Txt.s(R.string.widget_status_on_watch) else null, done)
    }

    val race = races.filter { it.date >= today }.minByOrNull { it.date }
    val countdown = race?.let { CountdownInfo(Dates.daysBetween(today, it.date), "${raceShort(it.distance)} ${fmtDot(it.date)}") }

    return WidgetData(true, rows, doneKm, week?.targetKm, todayInfo, countdown)
}

fun weekProgress(d: WidgetData): String? =
    d.weekTargetKm?.let { "${fmtNum(Math.round(d.weekDoneKm).toDouble())} / ${fmtNum(it)} km" }

fun typeName(t: WorkoutType) = typeLabel(t)
/** Example content for the widget picker's previews, in the phone's language. */
fun sampleWidgetData(): WidgetData {
    val intervals = Txt.s(R.string.sample_intervals)
    val intervalsSub = Txt.s(R.string.sample_intervals_sub)
    return WidgetData(
        hasPlan = true,
        rows = listOf(
            UpcomingRow(Txt.s(R.string.widget_dow_today), "22", intervals, intervalsSub, WorkoutType.INTERVALS, true),
            UpcomingRow(DAY_SHORT[3].replaceFirstChar { it.uppercase() }, "24", Txt.s(R.string.sample_easy), Txt.s(R.string.sample_easy_sub), WorkoutType.EASY, false),
            UpcomingRow(DAY_SHORT[5].replaceFirstChar { it.uppercase() }, "26", Txt.s(R.string.sample_tempo), Txt.s(R.string.sample_tempo_sub), WorkoutType.TEMPO, false),
        ),
        weekDoneKm = 14.0, weekTargetKm = 38.0,
        today = TodayInfo(intervals, intervalsSub, WorkoutType.INTERVALS, Txt.s(R.string.widget_status_on_watch), false),
        countdown = CountdownInfo(110, "HM 11.04"),
    )
}
