package com.dlaczny.runningrhythms.data

import com.dlaczny.runningrhythms.domain.Activity
import com.dlaczny.runningrhythms.domain.Athlete
import com.dlaczny.runningrhythms.domain.InsightsState
import com.dlaczny.runningrhythms.domain.NotificationSettings
import com.dlaczny.runningrhythms.domain.Plan
import com.dlaczny.runningrhythms.domain.Race
import com.dlaczny.runningrhythms.domain.ShoeData
import com.dlaczny.runningrhythms.domain.WatchSettings
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonPrimitive

/** Version of the JSON backup format. Bump it when an older app could no longer read the file; new optional fields do not need it. */
const val BACKUP_FORMAT_VERSION = 1

/**
 * Everything the app knows, as one file: plan, races, runs, shoes and settings. The Garmin sign-in and the host server's
 * token are never part of it, and neither is the change log.
 */
@Serializable
data class Backup(
    val formatVersion: Int,
    /** ISO instant. */
    val createdAt: String,
    val appVersion: String,
    val plan: Plan? = null,
    val races: List<Race>? = null,
    val activities: List<Activity> = emptyList(),
    val shoes: ShoeData? = null,
    val athlete: Athlete? = null,
    val insights: InsightsState? = null,
    val notifications: NotificationSettings? = null,
    val watch: WatchSettings? = null,
)

/** The file is not a backup this version can read. */
class BackupException(val reason: Reason) : Exception(reason.message) {
    enum class Reason(val message: String) {
        NOT_A_BACKUP("This is not a Running Rhythms backup, or the file is damaged."),
        TOO_NEW("This backup was made by a newer version of the app. Update the app first."),
    }
}

object BackupFormat {
    /** Every value is written, so a later change of a default never changes a restored setting. */
    private val json = Json(RrJson) { encodeDefaults = true }

    fun encode(b: Backup): String = json.encodeToString(Backup.serializer(), b)

    fun decode(text: String): Backup {
        val root = runCatching { json.parseToJsonElement(text.removePrefix("\uFEFF")) as? JsonObject }.getOrNull()
        val version = runCatching { root?.get("formatVersion")?.jsonPrimitive?.intOrNull }.getOrNull()
            ?: throw BackupException(BackupException.Reason.NOT_A_BACKUP)
        if (version > BACKUP_FORMAT_VERSION) throw BackupException(BackupException.Reason.TOO_NEW)
        return runCatching { json.decodeFromJsonElement(Backup.serializer(), root!!) }.getOrNull()
            ?: throw BackupException(BackupException.Reason.NOT_A_BACKUP)
    }
}
