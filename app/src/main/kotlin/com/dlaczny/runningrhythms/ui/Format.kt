package com.dlaczny.runningrhythms.ui

import com.dlaczny.runningrhythms.R
import com.dlaczny.runningrhythms.Txt
import com.dlaczny.runningrhythms.domain.Dates
import com.dlaczny.runningrhythms.domain.IsoDate
import com.dlaczny.runningrhythms.domain.Level
import com.dlaczny.runningrhythms.domain.PaceRange
import com.dlaczny.runningrhythms.domain.Phase
import com.dlaczny.runningrhythms.domain.RaceDistance
import com.dlaczny.runningrhythms.domain.Durations
import com.dlaczny.runningrhythms.domain.WorkoutType
import java.util.Locale

/** Weekday names, Monday first, in the language of the phone. */
val DAY_SHORT: List<String> get() = Txt.list(R.array.day_short)
val DAY_LONG: List<String> get() = Txt.list(R.array.day_long)
val DAY_TAG: List<String> get() = Txt.list(R.array.day_tag)
private val MONTHS: List<String> get() = Txt.list(R.array.months_short)
private val MONTHS_GEN: List<String> get() = Txt.list(R.array.months_gen)

/** "Wed 24 Dec" */
fun fmtDate(d: IsoDate): String {
    val p = Dates.parse(d)
    return Txt.s(R.string.fmt_date, DAY_SHORT[Dates.weekday(d)], p.dayOfMonth, MONTHS[p.monthValue - 1])
}

/** A decimal number with one place in the phone's decimal separator. */
private fun oneDecimal(n: Double): String = String.format(Locale.getDefault(), "%.1f", n)

fun fmtKm(km: Double): String = if (km == Math.floor(km)) "${km.toLong()} km" else "${oneDecimal(km)} km"

fun fmtPace(r: PaceRange): String =
    if (r.fast == r.slow) "${Durations.formatPace(r.fast.toDouble())}/km"
    else "${Durations.formatPace(r.fast.toDouble())}–${Durations.formatPace(r.slow.toDouble())}/km"

fun raceLabel(d: RaceDistance) = when (d) {
    RaceDistance.FIVE_K -> Txt.s(R.string.race_5k)
    RaceDistance.TEN_K -> Txt.s(R.string.race_10k)
    RaceDistance.HALF -> Txt.s(R.string.race_half)
    RaceDistance.MARATHON -> Txt.s(R.string.race_marathon)
}

fun phaseLabel(p: Phase) = when (p) {
    Phase.RECOVERY -> Txt.s(R.string.phase_recovery)
    Phase.BASE -> Txt.s(R.string.phase_base)
    Phase.BUILD -> Txt.s(R.string.phase_build)
    Phase.PEAK -> Txt.s(R.string.phase_peak)
    Phase.TAPER -> Txt.s(R.string.phase_taper)
}

fun levelLabel(l: Level) = when (l) {
    Level.BEGINNER -> Txt.s(R.string.level_beginner)
    Level.INTERMEDIATE -> Txt.s(R.string.level_intermediate)
    Level.ADVANCED -> Txt.s(R.string.level_advanced)
}

fun typeLabel(t: WorkoutType) = when (t) {
    WorkoutType.EASY -> Txt.s(R.string.type_easy)
    WorkoutType.LONG -> Txt.s(R.string.type_long)
    WorkoutType.TEMPO -> Txt.s(R.string.type_tempo)
    WorkoutType.INTERVALS -> Txt.s(R.string.type_intervals)
    WorkoutType.HILLS -> Txt.s(R.string.type_hills)
    WorkoutType.PROGRESSION -> Txt.s(R.string.type_progression)
    WorkoutType.FARTLEK -> Txt.s(R.string.type_fartlek)
    WorkoutType.TIME_TRIAL -> Txt.s(R.string.type_time_trial)
    WorkoutType.RACE -> Txt.s(R.string.type_race)
    WorkoutType.CUSTOM -> Txt.s(R.string.type_custom)
}

/** 12.5 → "12.5" (or "12,5" where that is the decimal separator), 12.0 → "12" */
fun fmtNum(n: Double): String = if (n == Math.floor(n)) n.toLong().toString() else oneDecimal(n)

/** "22.12" */
fun fmtDot(d: IsoDate): String { val p = Dates.parse(d); return "%02d.%02d".format(p.dayOfMonth, p.monthValue) }

/** "11.04.2027" */
fun fmtDotYear(d: IsoDate): String = "${fmtDot(d)}.${Dates.parse(d).year}"

/** "Tuesday 22.12" */
fun fmtDayDot(d: IsoDate): String = Txt.s(R.string.fmt_day_dot, DAY_LONG[Dates.weekday(d)], fmtDot(d))

/** "Tuesday, December 22" */
fun fmtLongDate(d: IsoDate): String {
    val p = Dates.parse(d)
    return Txt.s(R.string.fmt_long_date, DAY_LONG[Dates.weekday(d)].replaceFirstChar { it.uppercase() }, p.dayOfMonth, MONTHS_GEN[p.monthValue - 1])
}

/** "December 21–27" or "December 28 – January 3" */
fun fmtWeekRange(monday: IsoDate): String {
    val a = Dates.parse(monday); val b = Dates.parse(Dates.addDays(monday, 6))
    return if (a.monthValue == b.monthValue) Txt.s(R.string.fmt_week_range_same, a.dayOfMonth, b.dayOfMonth, MONTHS_GEN[b.monthValue - 1])
    else Txt.s(R.string.fmt_week_range_diff, a.dayOfMonth, MONTHS_GEN[a.monthValue - 1], b.dayOfMonth, MONTHS_GEN[b.monthValue - 1])
}

fun raceKm(d: RaceDistance) = when (d) {
    RaceDistance.FIVE_K -> Txt.s(R.string.race_5k)
    RaceDistance.TEN_K -> Txt.s(R.string.race_10k)
    RaceDistance.HALF -> Txt.s(R.string.race_km_half)
    RaceDistance.MARATHON -> Txt.s(R.string.race_km_marathon)
}

fun raceShort(d: RaceDistance) = when (d) {
    RaceDistance.FIVE_K -> "5K"
    RaceDistance.TEN_K -> "10K"
    RaceDistance.HALF -> "HM"
    RaceDistance.MARATHON -> "M"
}

/** "4:15/km" from seconds per km. */
fun fmtPaceSec(sec: Double) = "${Durations.formatPace(sec)}/km"
