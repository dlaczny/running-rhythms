package com.dlaczny.runningrhythms.domain

import java.time.Duration
import java.time.Instant
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class AutoSyncTest {
    private val now = Instant.parse("2026-05-10T12:00:00Z")

    @Test
    fun `runs are downloaded at most once an hour`() {
        assertFalse(AutoSync.due("2026-05-10T11:00:01Z", now))
        assertTrue(AutoSync.due("2026-05-10T11:00:00Z", now))
        assertTrue(AutoSync.due("2026-05-09T12:00:00Z", now))
    }

    @Test
    fun `the caller can ask for fresher runs`() {
        assertTrue(AutoSync.due("2026-05-10T11:44:00Z", now, maxAge = Duration.ofMinutes(15)))
        assertFalse(AutoSync.due("2026-05-10T11:46:00Z", now, maxAge = Duration.ofMinutes(15)))
    }

    @Test
    fun `never synced or unreadable time means a download is due`() {
        assertTrue(AutoSync.due(null, now))
        assertTrue(AutoSync.due("yesterday", now))
    }

    @Test
    fun `a failed attempt is repeated after ten minutes`() {
        assertFalse(AutoSync.due(null, now, failedAt = now.minusSeconds(599)))
        assertTrue(AutoSync.due(null, now, failedAt = now.minusSeconds(600)))
    }

    @Test
    fun `a clock moved back does not block downloads`() {
        assertTrue(AutoSync.due("2026-05-11T12:00:00Z", now, failedAt = now.plusSeconds(3600)))
    }
}
