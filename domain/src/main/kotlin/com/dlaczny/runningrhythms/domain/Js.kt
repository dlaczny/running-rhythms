package com.dlaczny.runningrhythms.domain

import kotlin.math.floor

// Number helpers that behave exactly like the JavaScript of the earlier prototype, so the port produces the
// same plans: Math.round rounds halves up (toward +∞), unlike kotlin.math.round (half-even).

/** JavaScript's Math.round. */
internal fun jsRound(x: Double): Double = floor(x + 0.5)

/** Rounds [n] to the nearest multiple of [step]. */
internal fun roundTo(n: Double, step: Double): Double = jsRound(n / step) * step

/** A number as JavaScript prints it in a template string: 6.0 → "6", 6.5 → "6.5". */
internal fun fmt(n: Double): String =
    if (n == floor(n) && kotlin.math.abs(n) < 1e15) n.toLong().toString() else n.toString()

/** Array.prototype.slice(0, end), including JavaScript's negative end counted from the back. */
internal fun <T> List<T>.jsTake(end: Int): List<T> = take(if (end < 0) maxOf(0, size + end) else end)
