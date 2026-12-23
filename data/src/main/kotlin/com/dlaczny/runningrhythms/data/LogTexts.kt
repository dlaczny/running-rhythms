package com.dlaczny.runningrhythms.data

import com.dlaczny.runningrhythms.domain.Lang

/**
 * The words the repository writes into the change log itself (when a change is undone) and the
 * language of the change diffs. The app supplies them from its string resources; the default is English.
 */
interface LogTexts {
    val lang: Lang get() = Lang.EN

    /** The log line for undoing a change whose summary was [summary]. */
    fun undone(summary: String): String = "Undone: $summary"

    /** The summary inside an undo entry written by [undone], or null when [summary] is not one. */
    fun unwrapUndone(summary: String): String? = summary.removePrefix("Undone: ").takeIf { summary.startsWith("Undone: ") }

    /** The log line for undoing an undo, which puts back the state from before it. */
    fun restored(innerSummary: String): String = "Restored the state from before the undo ($innerSummary)"

    /** Appended when the undo also undid later changes. */
    fun andLater(count: Int): String = " (and $count later ones)"

    companion object {
        val EN: LogTexts = object : LogTexts {}
    }
}
