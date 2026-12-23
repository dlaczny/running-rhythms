package com.dlaczny.runningrhythms.domain

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class ReliabilityTest {
    @Test
    fun `restored phone without a Garmin sign-in is asked to sign in`() {
        assertTrue(GarminSignInState.needsSignIn(GarminSignInState.ON, signedIn = false, lastSyncAt = "2026-12-20T10:00:00Z"))
        assertTrue(GarminSignInState.needsSignIn(GarminSignInState.EXPIRED, false, null))
        assertTrue(GarminSignInState.needsSignIn(null, false, "2026-12-20T10:00:00Z"))
    }

    @Test
    fun `never connected or disconnected on purpose is not asked`() {
        assertFalse(GarminSignInState.needsSignIn(null, false, null))
        assertFalse(GarminSignInState.needsSignIn(GarminSignInState.OFF, false, "2026-12-20T10:00:00Z"))
        assertFalse(GarminSignInState.needsSignIn(GarminSignInState.EXPIRED, signedIn = true, lastSyncAt = null))
    }

    @Test
    fun `versions compare by number`() {
        assertTrue(Updates.isNewer("v0.7.7", "0.7.6"))
        assertTrue(Updates.isNewer("0.10.0", "0.9.9"))
        assertTrue(Updates.isNewer("v1.0", "0.9.9"))
        assertFalse(Updates.isNewer("v0.7.6", "0.7.6"))
        assertFalse(Updates.isNewer("0.7.5", "0.7.6"))
        assertFalse(Updates.isNewer("v0.7.6.0", "0.7.6"))
        assertFalse(Updates.isNewer("latest", "0.7.6"))
        assertEquals(listOf(0, 8, 0), Updates.parse("v0.8.0-rc1"))
        assertNull(Updates.parse(""))
    }

    private val release = """{"tag_name":"v0.8.0","name":"Running Rhythms 0.8.0","html_url":"https://github.com/dlaczny/running-rhythms/releases/tag/v0.8.0",
        "draft":false,"prerelease":false,"body":"Notes","assets":[
        {"name":"running-rhythms-v0.8.0-debug.apk","browser_download_url":"https://github.com/x/debug.apk"},
        {"name":"running-rhythms-v0.8.0.apk","browser_download_url":"https://github.com/x/release.apk"}]}"""

    @Test
    fun `newer release is offered with the signed APK`() {
        val r = Updates.interpret(200, release, "0.7.6") as UpdateResult.Available
        assertEquals("v0.8.0", r.release.version)
        assertEquals("https://github.com/x/release.apk", r.release.apkUrl)
        assertEquals("Notes", r.release.notes)
    }

    @Test
    fun `same version is up to date`() {
        assertEquals(UpdateResult.UpToDate, Updates.interpret(200, release, "0.8.0"))
    }

    @Test
    fun `a private repository and other failures are reported, not thrown`() {
        assertEquals(UpdateResult.Unavailable(UpdateResult.Reason.NOT_FOUND), Updates.interpret(404, "{}", "0.7.6"))
        assertEquals(UpdateResult.Unavailable(UpdateResult.Reason.RATE_LIMITED), Updates.interpret(403, "{}", "0.7.6"))
        assertEquals(UpdateResult.Unavailable(UpdateResult.Reason.NETWORK), Updates.interpret(0, "", "0.7.6"))
        assertEquals(UpdateResult.Unavailable(UpdateResult.Reason.BAD_ANSWER), Updates.interpret(200, "not json", "0.7.6"))
        assertEquals(UpdateResult.Unavailable(UpdateResult.Reason.BAD_ANSWER), Updates.interpret(500, "", "0.7.6"))
    }

    @Test
    fun `pre-releases and drafts are not offered`() {
        val pre = release.replace("\"prerelease\":false", "\"prerelease\":true")
        assertEquals(UpdateResult.Unavailable(UpdateResult.Reason.BAD_ANSWER), Updates.interpret(200, pre, "0.7.6"))
    }
}
