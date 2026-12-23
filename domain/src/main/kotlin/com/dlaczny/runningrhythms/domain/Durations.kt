package com.dlaczny.runningrhythms.domain

import kotlin.math.roundToInt

object Durations {
    /** "m:ss" per km. */
    fun formatPace(secPerKm: Double): String {
        val s = secPerKm.roundToInt()
        return "${s / 60}:${(s % 60).toString().padStart(2, '0')}"
    }

    /** "m:ss" or "h:mm:ss". */
    fun formatDuration(totalSec: Double): String {
        val s = totalSec.roundToInt()
        val h = s / 3600
        val m = s % 3600 / 60
        val sec = (s % 60).toString().padStart(2, '0')
        return if (h > 0) "$h:${m.toString().padStart(2, '0')}:$sec" else "$m:$sec"
    }

    /** Parses "mm:ss" or "h:mm:ss" into seconds. Returns null for anything else. */
    fun parseDuration(text: String): Int? {
        val parts = text.trim().split(":")
        if (parts.size !in 2..3 || parts.any { p -> p.isEmpty() || !p.all(Char::isDigit) }) return null
        val nums = parts.map(String::toInt)
        if (nums.drop(1).any { it >= 60 }) return null
        return nums.fold(0) { acc, n -> acc * 60 + n }
    }
}
