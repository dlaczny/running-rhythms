package com.dlaczny.runningrhythms.domain

import java.time.LocalDate
import java.time.temporal.ChronoUnit

/** ISO calendar date, YYYY-MM-DD, with no time zone. Kept as text so dates compare as strings. */
typealias IsoDate = String

/** 0 = Monday … 6 = Sunday. */
typealias Weekday = Int

object Dates {
    private val ISO = Regex("""^\d{4}-\d{2}-\d{2}$""")

    fun parse(date: IsoDate): LocalDate {
        require(ISO.matches(date)) { "Invalid date \"$date\", expected YYYY-MM-DD" }
        return LocalDate.parse(date)
    }

    fun addDays(date: IsoDate, days: Int): IsoDate = parse(date).plusDays(days.toLong()).toString()

    fun daysBetween(from: IsoDate, to: IsoDate): Int = ChronoUnit.DAYS.between(parse(from), parse(to)).toInt()

    fun weekday(date: IsoDate): Weekday = parse(date).dayOfWeek.value - 1

    fun mondayOf(date: IsoDate): IsoDate = addDays(date, -weekday(date))

    fun today(): IsoDate = LocalDate.now().toString()
}
