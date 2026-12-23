package com.dlaczny.runningrhythms.domain

import java.time.Duration
import java.time.Instant

/** When runs are downloaded from Garmin without the runner asking for it. */
object AutoSync {
    /** Runs downloaded less than this long ago are fresh enough. */
    val INTERVAL: Duration = Duration.ofHours(1)

    /** After a failed download, wait this long before trying again on our own. */
    val RETRY: Duration = Duration.ofMinutes(10)

    /**
     * True when the runs are at least [maxAge] old and should be downloaded again. [lastSyncAt] is the last successful download
     * (ISO instant, null or unreadable: never), [failedAt] the last automatic attempt that failed.
     * A time in the future (the phone's clock was moved back) does not block a download.
     */
    fun due(lastSyncAt: String?, now: Instant, failedAt: Instant? = null, maxAge: Duration = INTERVAL): Boolean {
        val last = lastSyncAt?.let { runCatching { Instant.parse(it) }.getOrNull() }
        return !within(last, maxAge, now) && !within(failedAt, RETRY, now)
    }

    private fun within(at: Instant?, span: Duration, now: Instant): Boolean =
        at != null && !at.isAfter(now) && Duration.between(at, now) < span
}
