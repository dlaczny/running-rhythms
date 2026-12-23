package com.dlaczny.runningrhythms.domain

/**
 * Languages the generated texts (workout titles, notes, guide, comparisons, change summaries) exist in.
 * English is the default and the fallback for every other language.
 */
enum class Lang {
    EN, PL;

    companion object {
        /** Maps a BCP-47 / ISO language tag such as "pl", "pl-PL" or "cs" to a supported language (English if unsupported). */
        fun fromTag(tag: String?): Lang = when (tag?.substringBefore('-')?.substringBefore('_')?.lowercase()) {
            "pl" -> PL
            else -> EN
        }
    }
}
