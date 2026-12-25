package com.dlaczny.runningrhythms.host

import com.dlaczny.runningrhythms.domain.Dates
import com.dlaczny.runningrhythms.domain.Equipment
import com.dlaczny.runningrhythms.domain.Exercise
import com.dlaczny.runningrhythms.domain.ExerciseDef
import com.dlaczny.runningrhythms.domain.Exercises
import com.dlaczny.runningrhythms.domain.GenerateOptions
import com.dlaczny.runningrhythms.domain.Plan
import com.dlaczny.runningrhythms.domain.Strength
import com.dlaczny.runningrhythms.domain.SupportKind
import com.dlaczny.runningrhythms.domain.SupportSession
import com.dlaczny.runningrhythms.domain.SupportSettings
import com.dlaczny.runningrhythms.domain.label
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject

/**
 * Strength and mobility sessions for the AI: read them, change the settings, and add, edit, delete
 * or tick off single sessions. They change only these sessions, never the runs.
 */
class SupportTools(
    private val access: PlanAccess,
    private val guard: FutureGuard,
    private val writeLock: Mutex,
    private val newId: () -> String,
) {
    val tools: List<Tool> = listOf(
        Tool(
            "get_support_sessions",
            "Strength & mobility: the settings (null = never turned on) and the sessions with exercises, from today by default. They are not runs: no distance, not in mileage or the plan check.",
            schema("from" to prop("string", "Start date YYYY-MM-DD (default today)"), "to" to prop("string", "End date YYYY-MM-DD, inclusive (default 28 days from start)")),
            true,
        ) { get(it) },
        Tool(
            "list_exercises",
            "The exercise catalogue for strength & mobility: id, name, muscles, dose, needed equipment, instructions and a video search link. " +
                "By default only what the runner can do with the equipment set in the app. Use the ids in save_support_session: those exercises have an animation in the app.",
            schema(
                "kind" to prop("string", "strength or mobility (default both)"),
                "all" to prop("boolean", "true also lists exercises that need equipment the runner does not have"),
                "alternatives_to" to prop("string", "Exercise id: only what could replace it"),
            ),
            true,
        ) { listExercises(it) },
        Tool(
            "update_support_settings",
            "Turns strength & mobility on or off and sets how many sessions a week (0–3 each), their length in minutes, preferred weekdays and the equipment the runner has at home. " +
                "Future sessions are laid out again (done and hand-made ones stay); runs are not touched. Can be undone (undo_change).",
            schema(
                "enabled" to prop("boolean", "false removes the future sessions and turns the feature off (the other settings are kept); true turns it on"),
                "strength_per_week" to prop("integer", "0–3 (default 1)"),
                "mobility_per_week" to prop("integer", "0–3 (default 1)"),
                "minutes" to prop("integer", "Length of a session, 10–60 (default 20)"),
                "days" to buildJsonObject { put("type", "array"); put("description", "Preferred weekdays 0=Mon … 6=Sun; an empty list clears them"); putJsonObject("items") { put("type", "integer") } },
                "equipment" to buildJsonObject {
                    put("type", "array"); put("description", "Everything the runner has (replaces the old list; an empty list means bodyweight only). Exercises are picked to fit.")
                    putJsonObject("items") { put("type", "string"); putJsonArray("enum") { Equipment.entries.forEach { add(JsonPrimitive(it.key)) } } }
                },
                "single_weight" to prop("boolean", "true when the runner has only one dumbbell or kettlebell and not a pair: exercises made for two then show how to do them with one"),
                "reason" to prop("string", "Short reason"),
                required = listOf("reason"),
            ),
            false,
        ) { updateSettings(it) },
        Tool(
            "save_support_session",
            "Adds a session (no id) or changes one (id) from today on: date, kind (strength or mobility), title, minutes, exercises and an optional note. Take exercises from list_exercises by id; only a made-up one needs a name, and it has no animation. " +
                "A session changed by hand stays when the plan is regenerated.",
            schema(
                "id" to prop("string", "Session id to change; leave out to add"),
                "date" to prop("string", "YYYY-MM-DD"),
                "kind" to prop("string", "strength or mobility"),
                "title" to prop("string", "Title"),
                "minutes" to prop("integer", "Length, 10–60"),
                "exercises" to buildJsonObject {
                    put("type", "array"); put("description", "The whole list in order: [{id, detail}] with an id from list_exercises (detail defaults to the usual dose), or [{name, detail}] for your own exercise, e.g. {\"id\":\"plank\",\"detail\":\"3 × 40 s\"}")
                    putJsonObject("items") { put("type", "object") }
                },
                "note" to prop("string", "Note (empty removes it)"),
                "reason" to prop("string", "Short reason"),
                required = listOf("reason"),
            ),
            false,
        ) { save(it) },
        Tool(
            "delete_support_session",
            "Deletes a future strength or mobility session.",
            schema("id" to prop("string", "Session id"), "reason" to prop("string", "Short reason"), required = listOf("id", "reason")),
            false,
        ) { delete(it) },
        Tool(
            "complete_support_session",
            "Marks a session as done (or not done). Works for any day up to today.",
            schema("id" to prop("string", "Session id"), "done" to prop("boolean", "Default true"), "reason" to prop("string", "Short reason"), required = listOf("id", "reason")),
            false,
        ) { complete(it) },
    )

    private suspend fun plan(): Plan = access.plan() ?: throw ToolException("There is no plan in the app yet. Call get_onboarding, then create_plan.")

    private fun json(s: SupportSession) = buildJsonObject {
        put("id", s.id); put("date", s.date); put("weekday", WEEKDAYS[Dates.weekday(s.date)])
        put("kind", if (s.kind == SupportKind.STRENGTH) "strength" else "mobility")
        put("title", s.title); put("minutes", s.minutes); put("done", s.done); put("manual", s.manual)
        s.note?.let { put("note", it) }
        putJsonArray("exercises") { s.exercises.forEach { e -> add(buildJsonObject { e.def?.let { put("id", it.id) }; put("name", e.name(access.lang)); put("detail", e.detail) }) } }
    }

    private suspend fun get(args: JsonObject): JsonElement {
        val p = plan()
        val from = args.opt("from")?.let(::checkDate) ?: guard.today()
        val to = args.opt("to")?.let(::checkDate) ?: Dates.addDays(from, 28)
        return buildJsonObject {
            val s = p.profile.support
            if (s == null) put("settings", JsonNull) else putJsonObject("settings") {
                put("enabled", s.enabled)
                put("strengthPerWeek", s.strengthPerWeek); put("mobilityPerWeek", s.mobilityPerWeek); put("minutes", s.minutes)
                putJsonArray("days") { s.days.orEmpty().forEach { add(JsonPrimitive(it)) } }
                putJsonArray("equipment") { s.equipment.forEach { add(JsonPrimitive(it.key)) } }
                put("singleWeight", s.singleWeight)
            }
            put("sessions", buildJsonArray { p.supportSessions.orEmpty().filter { it.date in from..to }.forEach { add(json(it)) } })
        }
    }

    private suspend fun listExercises(args: JsonObject): JsonElement {
        val settings = access.plan()?.profile?.support
        val have = settings?.equipment.orEmpty()
        val kind = args.opt("kind")?.let(::kind)
        val of = args.opt("alternatives_to")
        if (of != null && Exercises.find(of) == null) throw ToolException("There is no exercise $of.")
        val everything = (args["all"] as? JsonPrimitive)?.booleanOrNull == true
        val usable = if (everything) Equipment.entries else have
        val list = (if (of != null) Exercises.alternatives(of, usable) else Exercises.all.filter { it.fits(usable) }).filter { kind == null || it.kind == kind }
        return buildJsonObject {
            putJsonArray("equipment") { have.forEach { add(JsonPrimitive(it.key)) } }
            putJsonArray("exercises") { list.forEach { add(json(it, have, settings?.singleWeight == true)) } }
        }
    }

    private fun json(e: ExerciseDef, have: List<Equipment>, singleWeight: Boolean) = buildJsonObject {
        val lang = access.lang
        put("id", e.id); put("name", e.name(lang)); put("kind", if (e.kind == SupportKind.STRENGTH) "strength" else "mobility")
        putJsonArray("muscles") { e.muscles.forEach { add(JsonPrimitive(it.label(lang))) } }
        put("dose", e.dose(lang))
        putJsonArray("needsAnyOf") { e.needs.forEach { add(JsonPrimitive(it.key)) } }
        put("available", e.fits(have))
        putJsonArray("howTo") { e.cues(lang, singleWeight).forEach { add(JsonPrimitive(it)) } }
        put("videoSearch", e.videoUrl(lang))
    }

    private fun equipment(e: JsonElement): Equipment = (e as? JsonPrimitive)?.contentOrNull?.let { Equipment.of(it) }
        ?: throw ToolException("equipment: ${Equipment.entries.joinToString { it.key }}")

    private fun kind(s: String) = when (s) {
        "strength" -> SupportKind.STRENGTH
        "mobility" -> SupportKind.MOBILITY
        else -> throw ToolException("kind: strength or mobility")
    }

    private suspend fun updateSettings(args: JsonObject): JsonElement = writeLock.withLock {
        val reason = reason(args)
        val p = plan()
        val today = guard.today()
        val enabled = (args["enabled"] as? JsonPrimitive)?.booleanOrNull
        val old = p.profile.support
        val newSettings: SupportSettings? = if (enabled == false) old?.copy(enabled = false) else {
            var s = (old ?: SupportSettings()).let { if (enabled == true) it.copy(enabled = true) else it }
            args.int("strength_per_week")?.let { s = s.copy(strengthPerWeek = it) }
            args.int("mobility_per_week")?.let { s = s.copy(mobilityPerWeek = it) }
            args.int("minutes")?.let { s = s.copy(minutes = it) }
            (args["days"] as? JsonArray)?.let { arr ->
                s = s.copy(days = arr.map { (it as? JsonPrimitive)?.intOrNull?.takeIf { d -> d in 0..6 } ?: throw ToolException("days: numbers 0–6") }.distinct().ifEmpty { null })
            }
            (args["equipment"] as? JsonArray)?.let { arr -> s = s.copy(equipment = arr.map(::equipment).distinct().sorted()) }
            (args["single_weight"] as? JsonPrimitive)?.booleanOrNull?.let { s = s.copy(singleWeight = it) }
            try { Strength.validate(s) } catch (e: IllegalArgumentException) { throw ToolException(e.message ?: "Invalid settings") }
            if (old?.enabled != true && enabled != true && args.keys.none { it in setOf("strength_per_week", "mobility_per_week", "minutes", "days", "equipment", "single_weight") }) throw ToolException("Strength & mobility is off. Pass enabled=true to turn it on.")
            s
        }
        if (newSettings == old) throw ToolException("Nothing changes.")
        val profile = p.profile.copy(support = newSettings)
        val generated = Strength.build(profile, p.weeks, p.workouts, access.lang, newId, today)
        val sessions = Strength.merge(p, generated, today)
        access.saveByAi(p.copy(profile = profile, supportSessions = sessions), "AI: strength & mobility settings changed. Reason: $reason")
        buildJsonObject { put("ok", true); put("sessionsFromToday", sessions.orEmpty().count { it.date >= today }) }
    }

    private suspend fun save(args: JsonObject): JsonElement = writeLock.withLock {
        val reason = reason(args)
        val p = plan()
        val today = guard.today()
        val id = args.opt("id")
        val before = id?.let { i -> p.supportSessions.orEmpty().firstOrNull { it.id == i } ?: throw ToolException("There is no session with id $i. Use get_support_sessions.") }
        if (before != null && before.date < today) throw ToolException("The session on ${before.date} is in the past; history is read-only.")
        val date = args.opt("date")?.let(::checkDate) ?: before?.date ?: throw ToolException("Missing field date")
        if (date < today) throw ToolException("The date $date is in the past.")
        val kind = args.opt("kind")?.let(::kind) ?: before?.kind ?: throw ToolException("Missing field kind")
        val minutes = args.int("minutes") ?: before?.minutes ?: p.profile.support?.minutes ?: 20
        if (minutes !in Strength.MINUTES) throw ToolException("minutes: ${Strength.MINUTES.first}–${Strength.MINUTES.last}")
        val exercises = (args["exercises"] as? JsonArray)?.map {
            val o = it as? JsonObject ?: throw ToolException("exercises: objects {id, detail} or {name, detail}")
            val exerciseId = o.opt("id")
            if (exerciseId != null) {
                val def = Exercises.find(exerciseId) ?: throw ToolException("exercises: there is no exercise $exerciseId. Use list_exercises.")
                return@map Exercise(def.name(access.lang), o.opt("detail")?.takeIf { d -> d.isNotBlank() } ?: def.dose(access.lang), def.id)
            }
            Exercise(o.opt("name")?.takeIf { n -> n.isNotBlank() } ?: throw ToolException("exercises: every exercise needs an id or a name"), o.opt("detail").orEmpty())
        } ?: before?.exercises ?: throw ToolException("Missing field exercises")
        if (exercises.isEmpty()) throw ToolException("exercises: at least one")
        val title = args.opt("title")?.takeIf { it.isNotBlank() } ?: before?.title ?: if (kind == SupportKind.STRENGTH) "Strength" else "Mobility"
        val note = if (args.containsKey("note")) args.opt("note")?.takeIf { it.isNotBlank() } else before?.note
        val s = SupportSession(before?.id ?: newId(), date, kind, title, minutes, exercises, note, before?.done ?: false, manual = true)
        val list = (p.supportSessions.orEmpty().filter { it.id != s.id } + s).sortedBy { it.date }
        access.saveByAi(p.copy(supportSessions = list), "AI: ${if (before == null) "added" else "changed"} ${title} ${date}. Reason: $reason")
        buildJsonObject { put("ok", true); put("session", json(s)) }
    }

    private suspend fun delete(args: JsonObject): JsonElement = writeLock.withLock {
        val reason = reason(args)
        val p = plan()
        val id = args.opt("id") ?: throw ToolException("Missing field id")
        val s = p.supportSessions.orEmpty().firstOrNull { it.id == id } ?: throw ToolException("There is no session with id $id. Use get_support_sessions.")
        if (s.date < guard.today()) throw ToolException("The session on ${s.date} is in the past; history is read-only.")
        access.saveByAi(p.copy(supportSessions = p.supportSessions.orEmpty().filter { it.id != id }), "AI: deleted ${s.title} ${s.date}. Reason: $reason")
        buildJsonObject { put("ok", true) }
    }

    private suspend fun complete(args: JsonObject): JsonElement = writeLock.withLock {
        val reason = reason(args)
        val p = plan()
        val id = args.opt("id") ?: throw ToolException("Missing field id")
        val done = (args["done"] as? JsonPrimitive)?.booleanOrNull ?: true
        val s = p.supportSessions.orEmpty().firstOrNull { it.id == id } ?: throw ToolException("There is no session with id $id. Use get_support_sessions.")
        if (s.date > guard.today()) throw ToolException("The session on ${s.date} is still ahead.")
        access.saveByAi(p.copy(supportSessions = p.supportSessions.orEmpty().map { if (it.id == id) it.copy(done = done) else it }), "AI: ${s.title} ${s.date} marked ${if (done) "done" else "not done"}. Reason: $reason")
        buildJsonObject { put("ok", true); put("done", done) }
    }

    private fun JsonObject.opt(key: String): String? = (this[key] as? JsonPrimitive)?.takeIf { it !is JsonNull }?.contentOrNull
    private fun JsonObject.int(key: String): Int? = (this[key] as? JsonPrimitive)?.let { it.intOrNull ?: it.contentOrNull?.toIntOrNull() }
    private fun reason(args: JsonObject) = args.opt("reason")?.takeIf { it.isNotBlank() } ?: throw ToolException("Missing field reason")
    private fun checkDate(s: String): String = try { Dates.parse(s); s } catch (e: Exception) { throw ToolException("Date must be YYYY-MM-DD: $s") }
    private fun prop(type: String, description: String) = buildJsonObject { put("type", type); put("description", description) }
    private fun schema(vararg props: Pair<String, JsonObject>, required: List<String> = emptyList()) = buildJsonObject {
        put("type", "object")
        putJsonObject("properties") { for ((k, v) in props) put(k, v) }
        if (required.isNotEmpty()) putJsonArray("required") { required.forEach { add(JsonPrimitive(it)) } }
    }

    private companion object {
        val WEEKDAYS = listOf("monday", "tuesday", "wednesday", "thursday", "friday", "saturday", "sunday")
    }
}
