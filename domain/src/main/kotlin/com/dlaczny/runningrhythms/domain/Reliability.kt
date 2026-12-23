package com.dlaczny.runningrhythms.domain

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/**
 * Whether the runner has to sign in to Garmin again. The Garmin tokens are kept out of backups, so a
 * phone restored from a backup has the plan and history but no sign-in; the same holds when Garmin
 * rejects the saved sign-in. Someone who never connected, or disconnected on purpose, is not asked.
 *
 * [link] is what the app last knew: "on" (was connected), "off" (disconnected by the runner),
 * "expired" (Garmin rejected it) or null (never recorded, e.g. an install from before this check).
 */
object GarminSignInState {
    const val ON = "on"
    const val OFF = "off"
    const val EXPIRED = "expired"

    fun needsSignIn(link: String?, signedIn: Boolean, lastSyncAt: String?): Boolean {
        if (signedIn) return false
        return when (link) {
            EXPIRED, ON -> true
            OFF -> false
            else -> lastSyncAt != null
        }
    }
}

/** A published release of the app. */
data class ReleaseInfo(val version: String, val name: String, val pageUrl: String, val apkUrl: String?, val notes: String)

/** What a check for a newer release found. */
sealed class UpdateResult {
    data object UpToDate : UpdateResult()
    data class Available(val release: ReleaseInfo) : UpdateResult()
    /** The releases cannot be read: private repository, no network, or GitHub limiting requests. */
    data class Unavailable(val reason: Reason) : UpdateResult()
    enum class Reason { NOT_FOUND, RATE_LIMITED, NETWORK, BAD_ANSWER }
}

/** Compares release versions such as "v0.7.6" and "0.8.0-rc1" by their numbers. */
object Updates {
    /** The numbers of a version, without a leading "v" and any suffix after "-" or "+": "v0.7.6-rc1" gives [0, 7, 6]. */
    fun parse(version: String): List<Int>? {
        val core = version.trim().removePrefix("v").removePrefix("V").substringBefore('-').substringBefore('+')
        if (core.isEmpty()) return null
        val parts = core.split('.').map { it.toIntOrNull() ?: return null }
        return parts
    }

    /** True when [latest] is higher than [current]. An unreadable version is never newer. */
    fun isNewer(latest: String, current: String): Boolean {
        val a = parse(latest) ?: return false
        val b = parse(current) ?: return false
        for (i in 0 until maxOf(a.size, b.size)) {
            val x = a.getOrElse(i) { 0 }
            val y = b.getOrElse(i) { 0 }
            if (x != y) return x > y
        }
        return false
    }

    /** Reads GitHub's "latest release" answer. Drafts and pre-releases are not offered. */
    fun parseRelease(body: String): ReleaseInfo? {
        val o = runCatching { Json.parseToJsonElement(body).jsonObject }.getOrNull() ?: return null
        if (o["draft"]?.jsonPrimitive?.booleanOrNull == true || o["prerelease"]?.jsonPrimitive?.booleanOrNull == true) return null
        val tag = o["tag_name"]?.jsonPrimitive?.contentOrNull ?: return null
        val page = o["html_url"]?.jsonPrimitive?.contentOrNull ?: return null
        if (!page.startsWith("https://")) return null
        val assets = (o["assets"] as? JsonArray).orEmpty().mapNotNull { it as? JsonObject }
        val apks = assets.mapNotNull {
            val name = it["name"]?.jsonPrimitive?.contentOrNull ?: return@mapNotNull null
            val url = it["browser_download_url"]?.jsonPrimitive?.contentOrNull ?: return@mapNotNull null
            if (name.endsWith(".apk", ignoreCase = true) && url.startsWith("https://")) name to url else null
        }
        // A properly signed APK is preferred over a debug-signed one: only that one can update an installed app in place.
        val apk = (apks.firstOrNull { !it.first.contains("debug", ignoreCase = true) } ?: apks.firstOrNull())?.second
        return ReleaseInfo(tag, o["name"]?.jsonPrimitive?.contentOrNull?.ifBlank { null } ?: tag, page, apk, o["body"]?.jsonPrimitive?.contentOrNull.orEmpty())
    }

    /** Turns the HTTP answer of the "latest release" call into a result. [code] 0 means no answer at all. */
    fun interpret(code: Int, body: String, current: String): UpdateResult = when {
        code == 0 -> UpdateResult.Unavailable(UpdateResult.Reason.NETWORK)
        // A private repository answers 404 to a caller who is not signed in.
        code == 404 -> UpdateResult.Unavailable(UpdateResult.Reason.NOT_FOUND)
        code == 403 || code == 429 -> UpdateResult.Unavailable(UpdateResult.Reason.RATE_LIMITED)
        code !in 200..299 -> UpdateResult.Unavailable(UpdateResult.Reason.BAD_ANSWER)
        else -> {
            val r = parseRelease(body)
            when {
                r == null -> UpdateResult.Unavailable(UpdateResult.Reason.BAD_ANSWER)
                isNewer(r.version, current) -> UpdateResult.Available(r)
                else -> UpdateResult.UpToDate
            }
        }
    }
}
