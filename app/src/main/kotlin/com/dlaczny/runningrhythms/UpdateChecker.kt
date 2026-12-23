package com.dlaczny.runningrhythms

import com.dlaczny.runningrhythms.domain.UpdateResult
import com.dlaczny.runningrhythms.domain.Updates
import java.net.HttpURLConnection
import java.net.URL

/**
 * Asks GitHub whether a newer release exists. Anonymous on purpose: no token or account is ever put in
 * the app, so while the repository is private GitHub answers "not found" and the check reports that it
 * cannot see any releases. Nothing about the runner or the plan is sent.
 */
object UpdateChecker {
    private const val LATEST = "https://api.github.com/repos/dlaczny/running-rhythms/releases/latest"

    /** The page where all releases are listed (opened when the check cannot see them). */
    const val RELEASES_PAGE = "https://github.com/dlaczny/running-rhythms/releases"

    fun check(currentVersion: String): UpdateResult {
        val (code, body) = try {
            val c = URL(LATEST).openConnection() as HttpURLConnection
            try {
                c.connectTimeout = 8000
                c.readTimeout = 8000
                c.setRequestProperty("Accept", "application/vnd.github+json")
                c.setRequestProperty("User-Agent", "running-rhythms-update-check")
                val status = c.responseCode
                val stream = if (status in 200..299) c.inputStream else c.errorStream
                status to (stream?.bufferedReader()?.use { it.readText() }.orEmpty())
            } finally {
                c.disconnect()
            }
        } catch (e: Exception) {
            0 to ""
        }
        return Updates.interpret(code, body, currentVersion)
    }
}
