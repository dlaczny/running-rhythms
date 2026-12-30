package com.dlaczny.runningrhythms.host

import com.dlaczny.runningrhythms.domain.Alternatives
import com.dlaczny.runningrhythms.domain.StepSerializer
import com.dlaczny.runningrhythms.domain.Dates
import com.dlaczny.runningrhythms.domain.Athlete
import com.dlaczny.runningrhythms.domain.Durations
import com.dlaczny.runningrhythms.domain.Guide
import com.dlaczny.runningrhythms.domain.HillAdvice
import com.dlaczny.runningrhythms.domain.Hills
import com.dlaczny.runningrhythms.domain.PlanInputException
import com.dlaczny.runningrhythms.domain.Race
import com.dlaczny.runningrhythms.domain.RaceDistance
import com.dlaczny.runningrhythms.domain.RacePriority
import com.dlaczny.runningrhythms.domain.Replan
import com.dlaczny.runningrhythms.domain.Generator
import com.dlaczny.runningrhythms.domain.Level
import com.dlaczny.runningrhythms.domain.PaceRange
import com.dlaczny.runningrhythms.domain.PaceZone
import com.dlaczny.runningrhythms.domain.Plan
import com.dlaczny.runningrhythms.domain.RepeatStep
import com.dlaczny.runningrhythms.domain.SimpleStep
import com.dlaczny.runningrhythms.domain.Step
import com.dlaczny.runningrhythms.domain.Watch
import com.dlaczny.runningrhythms.domain.WatchSettings
import com.dlaczny.runningrhythms.domain.WatchState
import com.dlaczny.runningrhythms.domain.Workout
import com.dlaczny.runningrhythms.domain.WorkoutType
import java.util.UUID
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject

val HostJson = Json {
    explicitNulls = false
    ignoreUnknownKeys = true
    encodeDefaults = false
}

/** A tool failed in a way the AI should hear about and can fix (bad id, past date, locked workout). */
class ToolException(message: String) : Exception(message)

class Tool(
    val name: String,
    val description: String,
    val inputSchema: JsonObject,
    /** True when the tool changes nothing. */
    val readOnly: Boolean,
    val run: suspend (JsonObject) -> JsonElement,
)

/**
 * The operations the AI has: reading the plan and runs, editing future workouts, asking for changes
 * it may not make itself, and undoing its own last change. REST and MCP both call these.
 */
class PlanTools(
    private val access: PlanAccess,
    private val guard: FutureGuard,
    private val proposals: ProposalBox,
    private val newId: () -> String = { UUID.randomUUID().toString() },
) {
    private val writeLock = Mutex()

    val tools: List<Tool> = listOf(
        read("get_overview", "Plan summary: today's date, profile, races, paces, weeks. Start here.", schema()) { overview() },
        read(
            "get_onboarding",
            "State of a first start: whether a plan exists, whether the welcome screens were finished, whether Garmin is connected (only the runner connects it, in the app), " +
                "how many races there are, and what to do next. Works with no plan. Without a plan, build the first one with create_plan.",
            schema(),
        ) { getOnboarding() },
        write(
            "create_plan",
            "Builds the FIRST plan when the app has none (otherwise use update_settings, save_race and regenerate_plan). Give either races (upcoming starts) or goal " +
                "(a distance some weeks ahead for a runner with no race booked). Everything else has defaults from the level. " +
                "With no current result the paces start from a cautious estimate for the level; pass current_result_km and current_result_time when the runner has one. " +
                "It goes into the change log (undo_change) and ends the welcome screens.",
            schema(
                "races" to buildJsonObject {
                    put("type", "array")
                    put("description", "Upcoming races: [{date, distance (5k, 10k, half, marathon), kind (target or training, default target), goal_time (H:MM:SS, optional), name (optional)}]")
                    putJsonObject("items") {
                        put("type", "object")
                        putJsonObject("properties") {
                            put("date", prop("string", "YYYY-MM-DD")); put("distance", prop("string", "5k, 10k, half or marathon"))
                            put("kind", prop("string", "target or training")); put("goal_time", prop("string", "H:MM:SS or MM:SS")); put("name", prop("string", "Name"))
                        }
                    }
                },
                "goal" to buildJsonObject {
                    put("type", "object")
                    put("description", "Instead of races: {distance, weeks (4–52, default by distance), goal_time optional}. The app puts a goal race on a Sunday that many weeks ahead.")
                    putJsonObject("properties") {
                        put("distance", prop("string", "5k, 10k, half or marathon")); put("weeks", prop("integer", "Weeks ahead")); put("goal_time", prop("string", "H:MM:SS or MM:SS"))
                    }
                },
                "run_days" to intArrayProp("Run days 0=Mon … 6=Sun, 2–7 days (default [1,3,6])"),
                "long_run_day" to prop("integer", "Long run day 0–6, one of run_days (default: the last run day)"),
                "level" to prop("string", "beginner, intermediate (default) or advanced"),
                "current_weekly_km" to prop("number", "Current weekly mileage (default by level)"),
                "longest_recent_run_km" to prop("number", "Longest run of the last few weeks, km (default 40% of the weekly mileage)"),
                "current_result_km" to prop("number", "Distance of the current result: 5, 10, 21.0975 or 42.195 (with current_result_time)"),
                "current_result_time" to prop("string", "Time of the current result H:MM:SS or MM:SS"),
                "start_date" to prop("string", "First day of the plan YYYY-MM-DD (default today)"),
                "reason" to prop("string", "Short reason (shown in the log)"),
                required = listOf("reason"),
            ),
        ) { createPlan(it) },
        write(
            "complete_onboarding",
            "Marks the welcome screens as done, so the app stops showing them on the phone. Use it when the runner chose to skip them. The plan is not touched.",
            schema("reason" to prop("string", "Short reason"), required = listOf("reason")),
        ) { completeOnboarding(it) },
        read(
            "get_app_guide",
            "How the app builds the plan, in words: races, regeneration, phases, mileage, paces (VDOT), level, week, Garmin, AI. " +
                "The same text as the app's \"How the app works\" screen. Pass section (id) to get a single section.",
            schema("section" to prop("string", "Section id: idea, races, regenerate, cycle, volume, paces, level, week, garmin, ai, data (optional)")),
        ) { getGuide(it) },
        read(
            "get_workouts",
            "List of workouts (without steps). From today by default. The editable field says whether the workout can be changed; recommendedShoes are the shoes you recommended for that kind of run (set_shoe_recommendation).",
            schema(
                "from" to prop("string", "Start date YYYY-MM-DD (default today)"),
                "to" to prop("string", "End date YYYY-MM-DD, inclusive"),
            ),
        ) { getWorkouts(it) },
        read("get_workout", "The full workout with all its steps. Workouts with uphill reps also have hill: the hill to look for on a map (gradient in %, minimum and ideal length and climb in metres), " +
            "worked out from the longest uphill rep and the runner's paces, so it follows the steps when they change. recommendedShoes: the shoes you recommended for this kind of run, as the runner sees them on the workout.", schema("id" to prop("string", "Workout id"), required = listOf("id"))) { getWorkout(it) },
        read(
            "get_activities",
            "Completed runs from Garmin (newest first): distance, time, heart rate, best segments. Read-only.",
            schema(
                "from" to prop("string", "Start date YYYY-MM-DD"),
                "to" to prop("string", "End date YYYY-MM-DD"),
                "limit" to prop("integer", "How many runs (default 30, max 200)"),
            ),
        ) { getActivities(it) },
        read(
            "compare_workout",
            "Compares a completed workout with the Garmin run: distance, time, average pace and, when the watch recorded laps, each segment too (pace against the range in the plan). " +
                "When the workout has no linked run it answers matched=false. Call refresh_runs first if the run is fresh.",
            schema("id" to prop("string", "Workout id"), required = listOf("id")),
        ) { compareWorkout(it) },
        read(
            "get_weekly_summary",
            "Weekly summary: what was done, missed, skipped and still ahead, planned and actual mileage, deviations from the plan per the Garmin comparison " +
                "and the change in the marathon forecast versus the previous week. The date parameter (any day of the week) selects the week, the current one by default. The text field is a ready-made description.",
            schema("date" to prop("string", "Any day of the week, YYYY-MM-DD (default: today)")),
        ) { weeklySummary(it) },
        read(
            "get_app_status",
            "State of the app itself: version, garminSignInNeeded (the saved Garmin sign-in is missing or expired, so runs cannot be synced until the runner signs in again in the app; " +
                "only the runner can do that), lastSyncAt (when runs were last downloaded from Garmin; the app does it itself when opened, at most once an hour, and in the background on workout days while doneEnabled is on; refresh_runs does it now), and whether a newer release exists (update: up_to_date / available / unknown, latestVersion, releaseUrl). Read-only; the runner installs updates.",
            schema(),
        ) { appStatus() },
        read(
            "get_plan_check",
            "Checks whether the plan is still on track, from the Garmin runs of the last 2–3 finished weeks: status on_track / behind / ahead / not_enough_data, " +
                "kilometres run against planned, missed workouts, hard sessions slower or faster than prescribed, and suggestReplan with suggestedWeeklyKm. " +
                "If suggestReplan is true, regenerate_from_actual rebuilds the plan from the real mileage. Call refresh_runs first so the data is current.",
            schema(),
        ) { planCheck() },
        read(
            "get_race_forecast",
            "Forecast for upcoming races: the time the runner could run today (nowSec) and the time expected on race day if the plan is followed (raceDaySec; for a marathon also the likely range raceDayFromSec to raceDayToSec), " +
                "against the goal time. verdict: comfortable / on_target / within_reach / stretch / unrealistic / no_goal / no_data; gapToGoalSec is positive when the forecast is slower than the goal. " +
                "The text field is a ready-made answer. If the goal is a stretch or unrealistic, a goal closer to the forecast can be set with save_race (then regenerate_plan). Without race_id, all upcoming races.",
            schema("race_id" to prop("string", "Race id (optional)")),
        ) { raceForecast(it) },
        read(
            "get_pace_insights",
            "Pace Insights: whether the planned paces still fit the runner, from the last hard sessions with Garmin laps and heart rate, separately for speed paces and endurance paces. " +
                "Status per source: monitoring (too few sessions), on_point, ahead / review (an offer with a new base race time is included, with the runs it rests on), variable or hold (pace and heart rate disagree: nothing is proposed). " +
                "A proposal needs at least 3 sessions over 10+ days, heart rate for all of them, and stays small. Also returns the history of accepted and declined offers. " +
                "raceOffer is there when a race or time trial of the last 28 days was clearly better than the plan expected; it is accepted or declined with source race. Call refresh_runs first.",
            schema(),
        ) { paceInsights() },
        write(
            "accept_pace_offer",
            "Accepts the current Pace Insights offer for a source (speed or endurance): its base race time changes and the plan is rebuilt from today, so only the paces of upcoming workouts change. " +
                "Structure and schedule stay. It goes into the change log and can be undone (undo_change), which also restores the old base time. Monitoring of that source restarts.",
            schema(
                "source" to prop("string", "speed, endurance, or race for raceOffer"),
                "reason" to prop("string", "Short reason"),
                required = listOf("source", "reason"),
            ),
        ) { acceptPaceOffer(it) },
        write(
            "decline_pace_offer",
            "Declines the current Pace Insights offer for a source and restarts its monitoring (a new offer needs new sessions and 14 days).",
            schema(
                "source" to prop("string", "speed, endurance, or race for raceOffer"),
                "reason" to prop("string", "Why: too_hard, too_easy, dont_trust, recording_issue, overtraining_worry or other"),
                required = listOf("source", "reason"),
            ),
        ) { declinePaceOffer(it) },
        write(
            "regenerate_from_actual",
            "Recalculates the plan from today starting at the mileage the runner really runs (default: suggestedWeeklyKm from get_plan_check) instead of continuing the planned volume. " +
                "Past and completed runs stay; manual workout changes stay by default. The change goes into the log and can be undone (undo_change).",
            schema(
                "reason" to prop("string", "Short reason"),
                "weekly_km" to prop("number", "Weekly kilometres to start from (default: suggestedWeeklyKm, the average of the last weeks)"),
                "manual_changes" to prop("string", "keep (default) or overwrite"),
                required = listOf("reason"),
            ),
        ) { regenerateFromActual(it) },
        read(
            "get_recovery",
            "Illness / return-to-training periods on the plan: from, severity (1-3), sick days and the last day the period still changes workouts.",
            schema(),
        ) { recoveryInfo() },
        write(
            "report_illness",
            "Runner is ill or not feeling 100%: eases upcoming workouts at once, then rebuilds gradually. Severity 1 = no hard sessions, shorter easy/long runs; " +
                "2 = only easy runs at ~60% volume, no pace targets, then a week at 80%; 3 = only short easy runs (max 5 km), then two rebuild weeks at 70% and 85%. " +
                "Races are never changed (check racesInside). It goes into the change log and can be undone (undo_change). A later plan regeneration keeps it.",
            schema(
                "severity" to prop("integer", "1, 2 or 3"),
                "from" to prop("string", "First day of illness YYYY-MM-DD (default today; up to 2 days back)"),
                "sick_days" to prop("integer", "How long the illness lasts, 1-21 (default by severity: 3, 5, 7)"),
                "note" to prop("string", "Optional note"),
                "reason" to prop("string", "Short reason for the change"),
                required = listOf("severity", "reason"),
            ),
        ) { reportIllness(it) },
        write(
            "end_illness",
            "Ends an illness period early (id from get_recovery) and restores the eased workouts from today on.",
            schema(
                "id" to prop("string", "Period id from get_recovery"),
                "reason" to prop("string", "Short reason for the change"),
                required = listOf("id", "reason"),
            ),
        ) { endIllness(it) },
        read(
            "get_missed_workouts",
            "Missed workouts from the last 10 days (no run and not marked as skipped), each with a suggestion: move to a free day or skip. " +
                "reschedule_missed_workout carries out the suggestion.",
            schema(),
        ) { missedWorkouts() },
        write(
            "reschedule_missed_workout",
            "Moves a missed past workout to a free day (action=move, date optional: defaults to the suggestion from get_missed_workouts) or marks it as skipped (action=skip). " +
                "It goes into the change log and can be undone (undo_change).",
            schema(
                "id" to prop("string", "Id of the missed workout"),
                "action" to prop("string", "move or skip"),
                "date" to prop("string", "New date YYYY-MM-DD for move (a free day from today); defaults to the suggestion"),
                "reason" to prop("string", "Short reason for the change"),
                required = listOf("id", "action", "reason"),
            ),
        ) { rescheduleMissed(it) },
        write(
            "refresh_runs",
            "Downloads runs from Garmin (the last six months) with the laps of the most recent completed workouts and matches them to the plan. Requires being signed in to Garmin in the app.",
            schema(),
        ) { syncRuns() },
        write(
            "update_workout",
            "Changes a future workout: title, description, type or steps. Distance and time are recalculated from the steps. " +
                "It is saved right away and goes into the change log. It does not change past or completed workouts.",
            schema(
                "id" to prop("string", "Workout id"),
                "reason" to prop("string", "Short reason for the change (shown in the log)"),
                "title" to prop("string", "New title"),
                "description" to prop("string", "New description"),
                "type" to prop("string", "easy, long, tempo, intervals, hills, progression, fartlek, time_trial, custom"),
                "steps" to stepsProp(),
                required = listOf("id", "reason"),
            ),
        ) { updateWorkout(it) },
        write(
            "set_workout_note",
            "Sets, changes or clears the note on a future workout (how it felt, what to watch, shoes to wear). Past and completed workouts are history and cannot be changed " +
                "(their notes can be read). The note stays on its day when the plan is regenerated. Pass an empty note to clear it.",
            schema(
                "id" to prop("string", "Workout id"),
                "note" to prop("string", "The note text (max 1000 characters); empty clears it"),
                "reason" to prop("string", "Short reason (shown in the log)"),
                required = listOf("id", "note", "reason"),
            ),
        ) { setWorkoutNote(it) },
        read(
            "export_plan_pdf",
            "Makes the training plan as a PDF (weeks, workouts with steps and paces, the runner's notes) and returns it as base64 in `base64`. " +
                "The same file can be fetched raw from GET /api/plan.pdf?from=&to= on this server. Defaults to the whole plan.",
            schema(
                "from" to prop("string", "First day YYYY-MM-DD (default: plan start)"),
                "to" to prop("string", "Last day YYYY-MM-DD (default: plan end)"),
            ),
        ) { exportPlanPdf(it) },
        write(
            "move_workout",
            "Moves a future workout to another date (today or later).",
            schema(
                "id" to prop("string", "Workout id"),
                "date" to prop("string", "New date YYYY-MM-DD"),
                "reason" to prop("string", "Short reason for the change"),
                required = listOf("id", "date", "reason"),
            ),
        ) { moveWorkout(it) },
        write(
            "swap_workouts",
            "Swaps the dates of two future workouts.",
            schema(
                "id_a" to prop("string", "Id of the first workout"),
                "id_b" to prop("string", "Id of the second workout"),
                "reason" to prop("string", "Short reason for the change"),
                required = listOf("id_a", "id_b", "reason"),
            ),
        ) { swapWorkouts(it) },
        write(
            "add_workout",
            "Adds a new workout on today or a later day.",
            schema(
                "date" to prop("string", "Date YYYY-MM-DD"),
                "type" to prop("string", "easy, long, tempo, intervals, hills, progression, fartlek, time_trial, custom"),
                "title" to prop("string", "Title"),
                "description" to prop("string", "Description"),
                "steps" to stepsProp(),
                "reason" to prop("string", "Short reason for the change"),
                required = listOf("date", "type", "title", "steps", "reason"),
            ),
        ) { addWorkout(it) },
        read(
            "list_workout_alternatives",
            "List of 2–3 replacements for a future workout (the \"Replace\" button in the app): a shorter version (kind=shorter) or a workout with a similar stimulus " +
                "(kind=similar: hills → intervals on the flat, tempo → tempo in segments, intervals → fartlek). A long run has no replacements: " +
                "replaceAllowed=false and the list holds only shortened versions (apply them with apply_workout_alternative); moving it is move_workout. " +
                "Each alternative has an id, a label and a full preview of the workout after the change.",
            schema("id" to prop("string", "Workout id"), required = listOf("id")),
        ) { listAlternatives(it) },
        write(
            "apply_workout_alternative",
            "Replaces a future workout with a chosen alternative from list_workout_alternatives (alternative = id, e.g. shorter-1, similar-1). " +
                "It also works on a long run, but only for a shortened version. Saved right away, goes into the change log (undo with undo_change). Does not change the past or completed workouts.",
            schema(
                "id" to prop("string", "Workout id"),
                "alternative" to prop("string", "Alternative id from list_workout_alternatives"),
                "reason" to prop("string", "Short reason for the change (shown in the log)"),
                required = listOf("id", "alternative", "reason"),
            ),
        ) { applyAlternative(it) },
        write(
            "remove_workout",
            "Removes a future workout (e.g. for a rest day). Does not remove races or past workouts.",
            schema("id" to prop("string", "Workout id"), "reason" to prop("string", "Short reason for the change"), required = listOf("id", "reason")),
        ) { removeWorkout(it) },
        read(
            "get_races",
            "List of races (past and future) the plan is built from. kind: target = a race for a result (the plan builds fitness and a taper), " +
                "training = a training race (replaces the long run in its week). planOutdated says whether the plan needs regenerating (regenerate_plan), because the races changed or the app has newer training rules.",
            schema(),
        ) { getRaces() },
        write(
            "save_race",
            "Adds a race or changes an existing one (pass id). The plan does not change right away: call regenerate_plan after changing races. " +
                "One race per week; distances only 5k, 10k, half, marathon.",
            schema(
                "id" to prop("string", "Id of an existing race to change; omit to add a new one"),
                "name" to prop("string", "Name, e.g. Warsaw Half Marathon (optional)"),
                "date" to prop("string", "Date YYYY-MM-DD"),
                "distance" to prop("string", "5k, 10k, half or marathon"),
                "kind" to prop("string", "target (for a result) or training (a training race)"),
                "goal_time" to prop("string", "Goal time H:MM:SS or MM:SS, only for target; an empty string removes the goal"),
                "reason" to prop("string", "Short reason for the change"),
                required = listOf("reason"),
            ),
        ) { saveRace(it) },
        write(
            "delete_race",
            "Removes a race from the list. Call regenerate_plan after changing races.",
            schema("id" to prop("string", "Race id"), "reason" to prop("string", "Short reason for the change"), required = listOf("id", "reason")),
        ) { deleteRace(it) },
        read(
            "get_shoes",
            "The runner's shoes: mileage (starting mileage + runs assigned to the shoe), notes, replacement mileage, and your recommendations for which shoe suits which kind of run. " +
                "The app decides nothing about shoes: you know the shoes, so you set the notes and recommendations (save_shoe, set_shoe_recommendation, set_run_shoe). " +
                "forecast (shoes with a replacement mileage): the planned workout on which the limit is reached (replaceDate), from the plan and your recommendations, so a shoe without a recommendation gets no date; " +
                "several shoes advised for the same kind of run share it equally. Runs since the shoe was added that have no shoe recorded are expected in it by the same recommendations (unrecordedKm); recording them with set_run_shoe makes it exact. " +
                "It follows every change of the plan, shoes and recommendations. " +
                "unassignedRuns lists recent runs with no shoe yet.",
            schema(),
        ) { getShoes() },
        write(
            "save_shoe",
            "Adds a pair of shoes or changes one (pass id). Empty string clears brand or notes. start_km is the mileage the shoes already had.",
            schema(
                "id" to prop("string", "Id of an existing shoe to change; omit to add a new one"),
                "name" to prop("string", "Name, e.g. Nike Pegasus 41"),
                "brand" to prop("string", "Brand (optional)"),
                "notes" to prop("string", "Notes: model, cushioning, plate, what it is good for (optional)"),
                "start_km" to prop("number", "Mileage the shoes already had when added (default 0)"),
                "retire_at_km" to prop("number", "Replace the shoes at about this mileage; 0 removes it"),
                "retired" to prop("boolean", "true when the shoes are no longer used"),
                "reason" to prop("string", "Short reason for the change"),
                required = listOf("reason"),
            ),
        ) { saveShoe(it) },
        write(
            "delete_shoe",
            "Removes a pair of shoes with its recommendation and run assignments. For worn-out shoes prefer save_shoe with retired=true, which keeps the history.",
            schema("id" to prop("string", "Shoe id"), "reason" to prop("string", "Short reason for the change"), required = listOf("id", "reason")),
        ) { deleteShoe(it) },
        write(
            "set_shoe_recommendation",
            "Sets which kinds of run this shoe is recommended for, with a short reason the runner sees (one recommendation per shoe; a new one replaces the old). " +
                "The app applies no rules of its own and only shows what you set here.",
            schema(
                "shoe_id" to prop("string", "Shoe id"),
                "run_types" to buildJsonObject {
                    put("type", "array"); put("description", "Kinds of run: easy, long, tempo, intervals, hills, progression, fartlek, race; [\"all\"] or an empty list = every run")
                    putJsonObject("items") { put("type", "string") }
                },
                "remove" to prop("boolean", "true removes this shoe's recommendation"),
                "reason" to prop("string", "Why these shoes for these runs (shown to the runner)"),
                required = listOf("shoe_id", "reason"),
            ),
        ) { setShoeRecommendation(it) },
        write(
            "set_run_shoe",
            "Records which shoe a run was done in, which adds its distance to the shoe's mileage. Give activity_ids or a from/to date range (all runs in it). Empty shoe_id unassigns.",
            schema(
                "shoe_id" to prop("string", "Shoe id; empty to remove the assignment"),
                "activity_ids" to buildJsonObject {
                    put("type", "array"); put("description", "Run (activity) ids from list_runs / get_shoes")
                    putJsonObject("items") { put("type", "integer") }
                },
                "from" to prop("string", "First date YYYY-MM-DD (with to)"),
                "to" to prop("string", "Last date YYYY-MM-DD (with from)"),
                "reason" to prop("string", "Short reason for the change"),
                required = listOf("reason"),
            ),
        ) { setRunShoe(it) },
        write(
            "regenerate_plan",
            "Recalculates the plan from today according to the race list. The past and completed runs stay; workouts sent to the watch are replaced. " +
                "Manual workout changes (alternatives, edits, added workouts; the manual field on a workout) stay on their days by default, and moved workouts (movedFrom) are moved again. " +
                "The change goes into the log and can be undone (undo_change).",
            schema(
                "reason" to prop("string", "Short reason"),
                "manual_changes" to prop("string", "keep (default) = keep manual workout changes, overwrite = replace them with the new plan. Overwrite only when the runner asks for it."),
                required = listOf("reason"),
            ),
        ) { regenerate(it) },
        read(
            "get_watch_status",
            "What is on the Garmin calendar (and so on the watch): signedIn, autoSend with its days, and for each workout of the next 14 days its state: current, outdated (changed or moved since it was sent) or not_sent. " +
                "Outdated workouts and ones removed from the plan (removalsLeft) are updated on Garmin automatically when the phone is online.",
            schema(),
        ) { watchStatus() },
        write(
            "send_to_watch",
            "Sends workouts to the Garmin calendar now: the given ids, or every workout of the next days (default 7). Anything outdated there is updated too. Needs the runner to be signed in to Garmin in the app.",
            schema(
                "ids" to buildJsonObject { put("type", "array"); put("description", "Workout ids (from today on)"); put("items", buildJsonObject { put("type", "string") }) },
                "days" to prop("integer", "Today and the days after it, 1-14 (default 7 when no ids are given)"),
            ),
        ) { sendToWatch(it) },
        write(
            "remove_from_watch",
            "Takes a workout off the Garmin calendar. The plan keeps it. While autoSend is on it would be sent again, so skip or remove the workout instead.",
            schema("id" to prop("string", "Workout id"), required = listOf("id")),
        ) { removeFromWatch(it) },
        write(
            "set_watch_settings",
            "Turns on or off sending the coming days to the watch automatically, and how many days ahead.",
            schema("auto_send" to prop("boolean", "Send the coming days automatically"), "days" to prop("integer", "How many days ahead, 1-14")),
        ) { setWatchSettings(it) },
        read(
            "export_backup",
            "The whole app as one backup file (JSON in `backup`): plan, races, runs, shoes, settings. No Garmin sign-in or server token. The same file can be fetched raw from GET /api/backup.",
            schema(),
        ) { buildJsonObject { put("ok", true); put("backup", backup()) } },
        write(
            "import_backup",
            "Restores a backup made by export_backup or in the app: the workouts from today on, races, shoes and settings replace the current ones. Past and completed workouts and runs stay as they are. " +
                "Only when the runner asks for it. It goes into the change log; undo_change brings the plan, races and shoes back, not the settings.",
            schema("backup" to prop("string", "The backup file's text"), "reason" to prop("string", "Short reason"), required = listOf("backup", "reason")),
        ) { importBackup(it) },
        read(
            "get_athlete",
            "Data from the Garmin account: the watch's race predictions, VO2max, personal records, max/resting/threshold heart rate and heart rate zones (lower bounds of Z1–Z5).",
            schema(),
        ) { getAthlete() },
        read(
            "get_notification_settings",
            "The phone's notifications, each with its own switch: today's workout (workoutEnabled, workoutTime), tomorrow's workout the evening before " +
                "(tomorrowEnabled, tomorrowTime; the only one off by default), a summary once a run completes a workout (doneEnabled; on workout days the phone checks Garmin about hourly until 22:00), " +
                "a button on a finished workout, in that notification and in the app, that copies the workout title and opens Strava for the runner to paste it (stravaTitle; shown only when Strava is installed), " +
                "a missed workout the next day with buttons to move or skip it (missedEnabled, missedTime; needs Garmin), races 7 days before, 1 day before and on the day (raceEnabled, raceTime), " +
                "an expired Garmin sign-in (garminEnabled) the weekly plan check (weeklyEnabled, weeklyDay 0=Mon…6=Sun, weeklyTime) and shoes with fewer than shoesKm kilometres left to their replacement mileage, " +
                "once per pair (shoesEnabled, shoesTime, shoesKm; the kilometres are those of the forecast in get_shoes). Times are HH:mm on the phone's clock. " +
                "No workout reminders come while the runner is ill or away. " +
                "Note: Android also needs the runner to allow notifications for the app once; only the runner can do that.",
            schema(),
        ) { notificationSettings() },
        write(
            "set_notification_settings",
            "Turns the phone's notifications on or off and sets their times. Pass only the fields to change. See get_notification_settings for what each one does.",
            schema(
                "workout_enabled" to prop("boolean", "Reminder of today's workout"),
                "workout_time" to prop("string", "Time of today's workout reminder, HH:mm"),
                "tomorrow_enabled" to prop("boolean", "Reminder of tomorrow's workout, the evening before"),
                "tomorrow_time" to prop("string", "Time of tomorrow's workout reminder, HH:mm"),
                "done_enabled" to prop("boolean", "Summary once a run completes a planned workout"),
                "strava_title" to prop("boolean", "Button on a finished workout that copies its title and opens Strava"),
                "missed_enabled" to prop("boolean", "Missed workout, the next day"),
                "missed_time" to prop("string", "Time of the missed workout notification, HH:mm"),
                "race_enabled" to prop("boolean", "Races: 7 days before, 1 day before and on the day"),
                "race_time" to prop("string", "Time of the race notifications, HH:mm"),
                "garmin_enabled" to prop("boolean", "Garmin needs a new sign-in"),
                "weekly_enabled" to prop("boolean", "Weekly plan check notification"),
                "weekly_day" to prop("integer", "Weekday of the weekly check, 0=Mon … 6=Sun"),
                "weekly_time" to prop("string", "Time of the weekly check, HH:mm"),
                "shoes_enabled" to prop("boolean", "Shoes due for replacement soon"),
                "shoes_time" to prop("string", "Time of the shoe notification, HH:mm"),
                "shoes_km" to prop("integer", "Notify when fewer than this many km are left, 1 to 1000 (default 100)"),
            ),
        ) { setNotificationSettings(it) },
        read(
            "get_best_run_time",
            "The best hour for the run on a day (today or up to two days ahead; default: the next planned workout within that time), from the hourly weather, daylight and busy times in the phone's calendars. " +
                "It rules out storms, then avoids rain, prefers daylight, and on hot days prefers the cooler hours around sunset. The same text is in the workout notification. " +
                "The calendar is used only as busy or free: titles are never read.",
            schema("date" to prop("string", "YYYY-MM-DD, today to two days ahead")),
        ) { bestRunTime(it) },
        read(
            "get_best_time_settings",
            "Settings of the suggested run hour: enabled, place (town; without it there is no weather or daylight), weather, daylight, calendar, calendarIds (null = all calendars visible on the phone), " +
                "from/to (hours the run must fit in, every day), heatFromC (feels-like °C from which cooler hours win), marginMin (free minutes kept before and after when the calendar is used), " +
                "and the phone's calendars to choose from. calendarAllowed says whether the runner gave Android's calendar permission; only the runner can do that, on the app's best-hour screen.",
            schema(),
        ) { bestTimeSettings() },
        write(
            "set_best_time_settings",
            "Changes how the app suggests the hour for a run. Pass only the fields to change.",
            schema(
                "enabled" to prop("boolean", "Suggest an hour at all"),
                "place" to prop("string", "Town where the runner runs, e.g. \"Kraków\"; an empty text removes it. If several match, the answer lists them: call again with place_index."),
                "place_index" to prop("integer", "Which of the listed towns, from 0"),
                "weather" to prop("boolean", "Use the weather"),
                "daylight" to prop("boolean", "Prefer daylight"),
                "calendar" to prop("boolean", "Avoid busy times in the phone's calendars"),
                "calendar_ids" to intArrayProp("Calendars to look at (ids from get_best_time_settings); an empty list means all visible ones"),
                "from" to prop("string", "Earliest start, HH:mm"),
                "to" to prop("string", "Latest finish, HH:mm"),
                "heat_from_c" to prop("integer", "Feels-like °C from which cooler hours win, 10–45"),
                "margin_min" to prop("integer", "Free minutes before and after the run, 0–120"),
            ),
        ) { setBestTimeSettings(it) },
        write(
            "update_settings",
            "Changes the training settings and recalculates the plan from today right away (like regenerate_plan). Pass only the fields to change. " +
                "Weekdays as numbers 0=Mon … 6=Sun. A new current_result (current result) resets the paces. The past stays, and the change can be undone (undo_change).",
            schema(
                "run_days" to intArrayProp("Run days, e.g. [1,3,6]; 2–7 days, must include the long run day"),
                "alt_run_days" to intArrayProp("Run days for every other week (weeks 2, 4, 6…); an empty list turns off alternating weeks"),
                "long_run_day" to prop("integer", "Long run day 0–6"),
                "level" to prop("string", "beginner, intermediate or advanced"),
                "current_weekly_km" to prop("number", "Current weekly mileage"),
                "longest_recent_run_km" to prop("number", "Longest run of the last few weeks, km"),
                "current_result_km" to prop("number", "Distance of the current result: 5, 10, 21.0975 or 42.195 (with current_result_time)"),
                "current_result_time" to prop("string", "Time of the current result H:MM:SS or MM:SS"),
                "time_off" to buildJsonObject {
                    put("type", "array")
                    put("description", "Full list of holidays/breaks (replaces the current one): [{from, to, label}]; an empty list removes all")
                    putJsonObject("items") {
                        put("type", "object")
                        putJsonObject("properties") { put("from", prop("string", "YYYY-MM-DD")); put("to", prop("string", "YYYY-MM-DD")); put("label", prop("string", "Label")) }
                    }
                },
                "reason" to prop("string", "Short reason for the change"),
                required = listOf("reason"),
            ),
        ) { updateSettings(it) },
        write(
            "propose_change",
            "An idea that cannot be done with the tools (e.g. a new app feature): it shows on the phone screen and nothing in the plan changes. Workouts, races and settings you change yourself.",
            schema(
                "title" to prop("string", "One sentence: what you propose"),
                "details" to prop("string", "Rationale and specifics (numbers, dates)"),
                required = listOf("title", "details"),
            ),
        ) { propose(it) },
        read(
            "list_changes",
            "Change log (newest first): who, when, what, and in diff exactly what changed (old → new).",
            schema("limit" to prop("integer", "How many entries (default 20)"), "with_diff" to prop("boolean", "Whether to include the differences (default true)")),
        ) { listChanges(it) },
        write(
            "undo_change",
            "Restores the plan and races to the state before the chosen log entry. Undoes that entry and all later ones. The undo is itself an entry, so it can be reversed.",
            schema("id" to prop("integer", "Entry id from list_changes"), required = listOf("id")),
        ) { undoChange(it) },
    ) + SupportTools(access, guard, writeLock, newId).tools

    private val byName = tools.associateBy { it.name }

    suspend fun call(name: String, args: JsonObject): JsonElement {
        val tool = byName[name] ?: throw ToolException("Unknown tool: $name")
        return tool.run(args)
    }

    // ---------- reading ----------

    private suspend fun requirePlan(): Plan = access.plan() ?: throw ToolException("There is no plan in the app yet. Call get_onboarding, then create_plan.")

    private suspend fun appStatus(): JsonElement {
        val a = access.appStatus()
        return buildJsonObject {
            put("version", a.version)
            put("garminSignInNeeded", a.garminSignInNeeded)
            a.lastSyncAt?.let { put("lastSyncAt", it) }
            put("update", a.update)
            a.latestVersion?.let { put("latestVersion", it) }
            a.releaseUrl?.let { put("releaseUrl", it) }
            a.updateNote?.let { put("updateNote", it) }
        }
    }

    private suspend fun getOnboarding(): JsonElement {
        val plan = access.plan()
        val races = access.races()
        val garmin = access.garminConnected()
        return buildJsonObject {
            put("today", guard.today())
            put("hasPlan", plan != null)
            put("onboardingDone", plan != null || access.onboardingDone())
            put("garminConnected", garmin)
            put("raceCount", races.count { it.date >= guard.today() })
            putJsonArray("next") {
                if (plan == null) add(JsonPrimitive("Build the first plan with create_plan: races (upcoming starts) or goal (distance and weeks), plus the level and run days."))
                else add(JsonPrimitive("The plan exists. Change it with update_settings, save_race and regenerate_plan."))
                if (!garmin) add(JsonPrimitive("Garmin is not connected. Only the runner can connect it (Settings → Garmin in the app); without it the plan works from the level or a result you pass in."))
            }
        }
    }

    private suspend fun completeOnboarding(args: JsonObject): JsonElement = writeLock.withLock {
        reason(args)
        access.setOnboardingDone(true)
        buildJsonObject { put("ok", true) }
    }

    private fun parseDistance(d: String): RaceDistance = try {
        HostJson.decodeFromJsonElement(RaceDistance.serializer(), JsonPrimitive(d))
    } catch (e: Exception) {
        throw ToolException("distance: allowed values are 5k, 10k, half, marathon")
    }

    private suspend fun createPlan(args: JsonObject): JsonElement = writeLock.withLock {
        val reason = reason(args)
        if (access.plan() != null) throw ToolException("The app already has a plan. Use update_settings, save_race and regenerate_plan to change it.")
        val today = guard.today()
        val start = optDate(args, "start_date") ?: today
        if (start < today) throw ToolException("start_date is in the past.")
        val level = when (val l = args.opt("level") ?: "intermediate") {
            "beginner" -> Level.BEGINNER; "intermediate" -> Level.INTERMEDIATE; "advanced" -> Level.ADVANCED
            else -> throw ToolException("level: beginner, intermediate or advanced")
        }
        val days = (args["run_days"]?.takeIf { it !is JsonNull }?.let { el ->
            val arr = el as? JsonArray ?: throw ToolException("run_days: a list of numbers 0–6")
            arr.map { (it as? JsonPrimitive)?.intOrNull?.takeIf { d -> d in 0..6 } ?: throw ToolException("run_days: days are numbers 0–6") }.distinct().sorted()
        } ?: listOf(1, 3, 6))
        if (days.size !in 2..7) throw ToolException("run_days: 2 to 7 days")
        val long = args["long_run_day"]?.intOrNullSafe() ?: days.last()
        if (long !in days) throw ToolException("The long run day (${WEEKDAYS.getOrNull(long) ?: long}) must be in run_days.")
        val weekly = args["current_weekly_km"]?.let { (it as? JsonPrimitive)?.doubleOrNull }
            ?: when (level) { Level.BEGINNER -> 10.0; Level.INTERMEDIATE -> 25.0; Level.ADVANCED -> 40.0 }
        if (weekly !in 0.0..250.0) throw ToolException("current_weekly_km: 0–250")
        val longest = args["longest_recent_run_km"]?.let { (it as? JsonPrimitive)?.doubleOrNull } ?: Math.round(weekly * 0.4 * 2) / 2.0
        if (longest !in 0.0..60.0) throw ToolException("longest_recent_run_km: 0–60")
        val rKm = args["current_result_km"]?.let { (it as? JsonPrimitive)?.doubleOrNull }
        val rTime = args.opt("current_result_time")
        if ((rKm == null) != (rTime == null)) throw ToolException("Pass current_result_km and current_result_time together.")
        val recent = if (rKm != null && rTime != null) {
            if (listOf(5.0, 10.0, 21.0975, 42.195).none { kotlin.math.abs(it - rKm) < 0.01 }) throw ToolException("current_result_km: 5, 10, 21.0975 or 42.195")
            com.dlaczny.runningrhythms.domain.RecentRace(rKm, parseGoal(rTime) ?: throw ToolException("current_result_time: H:MM:SS"))
        } else com.dlaczny.runningrhythms.domain.Onboarding.estimatedResult(level)

        val racesArg = args["races"]?.takeIf { it !is JsonNull }
        val goalArg = args["goal"]?.takeIf { it !is JsonNull }
        if ((racesArg == null) == (goalArg == null)) throw ToolException("Pass either races or goal.")
        val races: List<Race> = if (racesArg != null) {
            val arr = racesArg as? JsonArray ?: throw ToolException("races: a list of objects")
            arr.map { item ->
                val o = item as? JsonObject ?: throw ToolException("races: objects {date, distance}")
                val date = optDate(o, "date") ?: throw ToolException("races: missing date")
                if (date < start) throw ToolException("races: $date is before the plan starts.")
                val kind = when (o.opt("kind")) { null, "target" -> RacePriority.A; "training" -> RacePriority.B; else -> throw ToolException("kind: target or training") }
                val goal = o.opt("goal_time")?.let { parseGoal(it) }
                Race(newId(), o.opt("name")?.trim()?.ifEmpty { null }, date, parseDistance(o.opt("distance") ?: throw ToolException("races: missing distance")), if (kind == RacePriority.A) goal else null, kind)
            }
        } else {
            val o = goalArg as? JsonObject ?: throw ToolException("goal: an object {distance, weeks}")
            val dist = parseDistance(o.opt("distance") ?: throw ToolException("goal: missing distance"))
            val weeks = o["weeks"]?.intOrNullSafe() ?: com.dlaczny.runningrhythms.domain.Onboarding.suggestedWeeks(dist)
            if (weeks !in com.dlaczny.runningrhythms.domain.Onboarding.WEEKS_RANGE) throw ToolException("goal.weeks: ${com.dlaczny.runningrhythms.domain.Onboarding.WEEKS_RANGE.first}–${com.dlaczny.runningrhythms.domain.Onboarding.WEEKS_RANGE.last}")
            listOf(com.dlaczny.runningrhythms.domain.Onboarding.goalRace(dist, weeks, start, newId(), "Goal ${dist.label}", o.opt("goal_time")?.let { parseGoal(it) }))
        }
        if (races.isEmpty()) throw ToolException("Give at least one race or a goal.")
        races.groupBy { Dates.mondayOf(it.date) }.values.firstOrNull { it.size > 1 }?.let { throw ToolException("Two races in one week (${it.first().date}): the plan allows one per week.") }
        val profile = com.dlaczny.runningrhythms.domain.Profile(
            name = "", races = races.sortedBy { it.date }, recentRace = recent, currentWeeklyKm = weekly, longestRecentRunKm = longest,
            runDays = days, longRunDay = long, level = level, startDate = start,
        )
        val msg = try {
            access.createPlanByAi(profile, "AI: first plan created. Reason: $reason")
        } catch (e: PlanInputException) {
            throw ToolException(e.message ?: "The plan cannot be built.")
        }
        buildJsonObject {
            put("ok", true); put("message", msg)
            if (rKm == null) put("note", "No current result was given: paces start from a cautious estimate for the level. Pass current_result_* via update_settings when the runner has one.")
        }
    }

    private suspend fun overview(): JsonElement {
        val plan = access.plan() ?: return getOnboarding()
        val today = guard.today()
        return buildJsonObject {
            put("today", today)
            put("editableFrom", today)
            put("generatedAt", plan.createdAt)
            put("profile", HostJson.encodeToJsonElement(com.dlaczny.runningrhythms.domain.Profile.serializer(), plan.profile))
            put("paces", HostJson.encodeToJsonElement(MapSerializer(PaceZone.serializer(), PaceRange.serializer()), plan.paces))
            put("weeks", HostJson.encodeToJsonElement(ListSerializer(com.dlaczny.runningrhythms.domain.PlanWeek.serializer()), plan.weeks))
            put("workoutCount", plan.workouts.size)
            put("upcomingWorkoutCount", plan.workouts.count { it.date >= today })
            put("planOutdated", outdated(access.races()))
            // Made before the app's training rules changed: regenerate_plan brings the new ones in.
            put("madeWithOldTrainingRules", plan.hasOldRules)
            // The days the plan actually uses from today on (a light week leaves some run days free).
            val ahead = plan.workouts.filter { it.date >= today && it.date < Dates.addDays(today, 28) }
            putJsonObject("runDaysNext4Weeks") {
                for (d in 0..6) { val n = ahead.count { Dates.weekday(it.date) == d }; if (n > 0) put(WEEKDAYS[d], n) }
            }
            val est = com.dlaczny.runningrhythms.domain.Estimates.forPlan(plan)
            val nowEst = est.lastOrNull { plan.weeks[it.weekIndex].start <= today } ?: est.firstOrNull()
            putJsonObject("estimates") {
                put("explain", "now: time for today from current fitness; raceDay: estimate on race day if the plan is followed. Marathon: the slower of VDOT and the Tanda formula (mileage and pace from 8 weeks).")
                nowEst?.let { e -> putJsonObject("now") { for ((d, t) in e.times) put(d.name.lowercase(), Durations.formatDuration(t)) } }
                putJsonArray("raceDay") {
                    for (r in access.races().filter { it.date >= today }) {
                        val e = com.dlaczny.runningrhythms.domain.Estimates.forRace(plan, r, est) ?: continue
                        add(buildJsonObject { put("raceId", r.id); put("date", r.date); put("time", Durations.formatDuration(e.times.getValue(r.distance))) })
                    }
                }
            }
            put("note", "profile.runDays are the days the runner can run; the plan need not use all of them (see runDaysNext4Weeks).")
            put("permissions", buildJsonArray {
                for (a in AiPolicy.areas) add(buildJsonObject { put("area", a.label); put("access", a.access.name.lowercase()) })
            })
        }
    }

    private suspend fun getWorkouts(args: JsonObject): JsonElement {
        val plan = requirePlan()
        val from = optDate(args, "from") ?: guard.today()
        val to = optDate(args, "to")
        val list = plan.workouts.filter { it.date >= from && (to == null || it.date <= to) }.sortedBy { it.date }
        val shoes = access.shoes()
        return buildJsonArray { for (w in list) add(summary(w, shoes)) }
    }

    private fun summary(w: Workout, shoes: com.dlaczny.runningrhythms.domain.ShoeData? = null) = buildJsonObject {
        put("id", w.id)
        put("date", w.date)
        put("weekday", WEEKDAYS[Dates.weekday(w.date)])
        put("type", HostJson.encodeToJsonElement(WorkoutType.serializer(), w.type))
        put("title", w.title)
        put("plannedKm", w.plannedKm)
        put("estDurationSec", w.estDurationSec)
        put("completed", w.completedActivityId != null)
        put("status", when {
            w.completedActivityId != null -> "done"
            w.skipped != null -> "skipped"
            w.date < guard.today() -> "missed"
            else -> "planned"
        })
        if (w.manual) put("manual", true)
        w.note?.let { put("note", it) }
        w.completedActivityId?.let { put("activityId", it) }
        w.moreActivityIds?.let { ids -> putJsonArray("moreActivityIds") { ids.forEach { add(JsonPrimitive(it)) } } }
        w.movedFrom?.let { put("movedFrom", it) }
        if (w.skipped != null) put("skipped", w.skipped)
        if (w.raceId != null) put("race", true)
        if (w.garmin != null) { put("onWatch", true); if (Watch.state(w) == WatchState.OUTDATED) put("watchOutdated", true) }
        shoes?.let { putShoes(w, it) }
        put("editable", editLock(w) == null)
    }

    private fun JsonObjectBuilder.putShoes(w: Workout, shoes: com.dlaczny.runningrhythms.domain.ShoeData) {
        val advised = if (w.completedActivityId == null) shoes.recommendedFor(w.type) else emptyList()
        if (advised.isNotEmpty()) putJsonArray("recommendedShoes") {
            advised.forEach { (shoe, advice) -> add(buildJsonObject { put("id", shoe.id); put("name", shoe.name); put("reason", advice.reason) }) }
        }
    }

    private suspend fun getWorkout(args: JsonObject): JsonElement {
        val plan = requirePlan()
        val w = find(plan, str(args, "id"))
        val shoes = access.shoes()
        return buildJsonObject {
            put("workout", HostJson.encodeToJsonElement(Workout.serializer(), w))
            putHill(w, plan)
            putShoes(w, shoes)
            put("editable", editLock(w) == null)
            editLock(w)?.let { put("lockedBecause", it) }
        }
    }

    private fun JsonObjectBuilder.putHill(w: Workout, plan: Plan) {
        Hills.advice(w, plan)?.let { put("hill", HostJson.encodeToJsonElement(HillAdvice.serializer(), it)) }
    }

    private suspend fun getActivities(args: JsonObject): JsonElement {
        val from = optDate(args, "from")
        val to = optDate(args, "to")
        val limit = (args["limit"]?.intOrNullSafe() ?: 30).coerceIn(1, 200)
        val list = access.activities().filter { (from == null || it.date >= from) && (to == null || it.date <= to) }
            .sortedByDescending { it.startLocal }.take(limit)
        return HostJson.encodeToJsonElement(ListSerializer(com.dlaczny.runningrhythms.domain.Activity.serializer()), list)
    }

    private suspend fun compareWorkout(args: JsonObject): JsonElement {
        val plan = requirePlan()
        val w = find(plan, str(args, "id"))
        val a = w.run(access.activities().associateBy { it.id })
            ?: return buildJsonObject {
                put("matched", false)
                put("workout", summary(w))
                put("note", "This workout has no linked Garmin run. If there was a run, call refresh_runs; get_missed_workouts lists missed workouts.")
            }
        val c = com.dlaczny.runningrhythms.domain.Compare.compare(w, a, access.lang)
        return buildJsonObject {
            put("matched", true)
            put("workout", summary(w))
            put("activity", buildJsonObject { put("id", a.id); put("name", a.name); put("startLocal", a.startLocal); a.avgHr?.let { put("avgHr", it) } })
            put("comparison", HostJson.encodeToJsonElement(com.dlaczny.runningrhythms.domain.Comparison.serializer(), c))
        }
    }

    private suspend fun weeklySummary(args: JsonObject): JsonElement {
        val plan = requirePlan()
        val today = guard.today()
        val s = com.dlaczny.runningrhythms.domain.WeeklySummary.build(plan, access.activities(), today, optDate(args, "date") ?: today, access.lang)
        return HostJson.encodeToJsonElement(com.dlaczny.runningrhythms.domain.WeekSummary.serializer(), s)
    }

    private suspend fun planCheck(): JsonElement {
        val plan = requirePlan()
        val c = com.dlaczny.runningrhythms.domain.PlanChecks.check(plan, access.activities(), guard.today(), access.lang)
        return HostJson.encodeToJsonElement(com.dlaczny.runningrhythms.domain.PlanCheck.serializer(), c)
    }

    private suspend fun raceForecast(args: JsonObject): JsonElement {
        val plan = requirePlan()
        val id = args.opt("race_id")
        val races = access.races().let { all -> if (id == null) all else all.filter { it.id == id }.ifEmpty { throw ToolException("No race with id \"$id\".") } }
        val f = com.dlaczny.runningrhythms.domain.RaceForecasts.forPlan(plan, races, guard.today(), access.lang)
        return buildJsonArray {
            for (x in f) add(HostJson.encodeToJsonElement(com.dlaczny.runningrhythms.domain.RaceForecast.serializer(), x))
        }
    }

    private suspend fun notificationSettings(): JsonElement =
        notifJson(access.notificationSettings())

    /** Written out field by field: the JSON config leaves defaults out, and the AI needs to see every value. */
    private fun notifJson(n: com.dlaczny.runningrhythms.domain.NotificationSettings) = buildJsonObject {
        put("workoutEnabled", n.workoutEnabled); put("workoutTime", n.workoutTime)
        put("tomorrowEnabled", n.tomorrowEnabled); put("tomorrowTime", n.tomorrowTime)
        put("doneEnabled", n.doneEnabled); put("stravaTitle", n.stravaTitle)
        put("missedEnabled", n.missedEnabled); put("missedTime", n.missedTime)
        put("raceEnabled", n.raceEnabled); put("raceTime", n.raceTime)
        put("garminEnabled", n.garminEnabled)
        put("weeklyEnabled", n.weeklyEnabled); put("weeklyDay", n.weeklyDay); put("weeklyTime", n.weeklyTime)
        put("shoesEnabled", n.shoesEnabled); put("shoesTime", n.shoesTime); put("shoesKm", n.shoesKm)
    }

    private suspend fun setNotificationSettings(args: JsonObject): JsonElement = writeLock.withLock {
        fun flag(key: String): Boolean? = args[key]?.takeIf { it !is JsonNull }?.let {
            (it as? JsonPrimitive)?.booleanOrNull ?: throw ToolException("$key: true or false")
        }
        val old = access.notificationSettings()
        var n = old
        flag("workout_enabled")?.let { n = n.copy(workoutEnabled = it) }
        flag("weekly_enabled")?.let { n = n.copy(weeklyEnabled = it) }
        flag("tomorrow_enabled")?.let { n = n.copy(tomorrowEnabled = it) }
        flag("done_enabled")?.let { n = n.copy(doneEnabled = it) }
        flag("strava_title")?.let { n = n.copy(stravaTitle = it) }
        flag("missed_enabled")?.let { n = n.copy(missedEnabled = it) }
        flag("race_enabled")?.let { n = n.copy(raceEnabled = it) }
        flag("garmin_enabled")?.let { n = n.copy(garminEnabled = it) }
        flag("shoes_enabled")?.let { n = n.copy(shoesEnabled = it) }
        args.opt("shoes_time")?.let { n = n.copy(shoesTime = it) }
        args["shoes_km"]?.takeIf { it !is JsonNull }?.let { el -> n = n.copy(shoesKm = el.intOrNullSafe() ?: throw ToolException("shoes_km: a whole number, 1 to 1000")) }
        args.opt("tomorrow_time")?.let { n = n.copy(tomorrowTime = it) }
        args.opt("missed_time")?.let { n = n.copy(missedTime = it) }
        args.opt("race_time")?.let { n = n.copy(raceTime = it) }
        args.opt("workout_time")?.let { n = n.copy(workoutTime = it) }
        args.opt("weekly_time")?.let { n = n.copy(weeklyTime = it) }
        args["weekly_day"]?.takeIf { it !is JsonNull }?.let { el -> n = n.copy(weeklyDay = el.intOrNullSafe() ?: throw ToolException("weekly_day: 0–6")) }
        n.problem()?.let { throw ToolException(it) }
        if (n == old) throw ToolException("Nothing changes.")
        access.saveNotificationSettings(n)
        buildJsonObject {
            put("ok", true)
            put("settings", notifJson(n))
            put("note", "Android shows notifications only if the runner has allowed them for the app (the app asks once; later it is under Settings → Notifications).")
        }
    }

    private suspend fun bestRunTime(args: JsonObject): JsonElement {
        val today = guard.today()
        val last = Dates.addDays(today, 2)
        val plan = access.plan()
        fun open(day: String) = plan?.workouts?.firstOrNull { it.date == day && it.skipped == null && it.completedActivityId == null }
        val day = args.opt("date")?.let { checkDate(it, "date") }
            ?: (0..2).map { Dates.addDays(today, it) }.firstOrNull { open(it) != null }
            ?: throw ToolException("No workout planned from $today to $last. Pass date to ask about a day anyway.")
        if (day < today || day > last) throw ToolException("The forecast reaches from $today to $last.")
        val s = access.notificationSettings().bestTime
        if (!s.enabled) throw ToolException("Suggestions are off. Turn them on with set_best_time_settings (enabled: true).")
        if (!s.active) throw ToolException("Nothing to go by yet: set a place or turn the calendar on with set_best_time_settings.")
        val w = open(day)
        val now = java.time.LocalDateTime.now().takeIf { it.toLocalDate().toString() == day }
        val r = access.bestRunTime(day, w?.estDurationSec ?: 3600.0, now)
        return buildJsonObject {
            put("date", day)
            put("workout", w?.title)
            put("minutes", ((w?.estDurationSec ?: 3600.0) / 60).toInt())
            val b = r.best
            if (b == null) put("note", "No suggestion: no data for that day, or no time left in the allowed hours.")
            else {
                put("start", b.start?.toLocalTime()?.toString()); put("end", b.end?.toLocalTime()?.toString())
                put("feelsC", b.feelsC); put("rainChance", b.rainChance); put("storm", b.storm); put("dark", b.dark)
                put("sunrise", b.sunrise?.toLocalTime()?.toString()); put("sunset", b.sunset?.toLocalTime()?.toString())
                put("text", com.dlaczny.runningrhythms.domain.BestTimes.text(b, access.lang))
            }
            put("weatherMissing", r.weatherMissing)
            put("calendarBlocked", r.calendarBlocked)
        }
    }

    private suspend fun bestTimeSettings(): JsonElement = bestTimeJson(access.notificationSettings().bestTime)

    private suspend fun bestTimeJson(s: com.dlaczny.runningrhythms.domain.BestTimeSettings): JsonObject {
        val calendars = access.calendars()
        val allowed = access.calendarAllowed()
        return buildJsonObject {
            put("enabled", s.enabled)
            put("place", s.place?.name)
            put("weather", s.weather); put("daylight", s.daylight); put("calendar", s.calendar)
            put("calendarAllowed", allowed)
            put("calendarIds", s.calendarIds?.let { ids -> buildJsonArray { ids.forEach { add(JsonPrimitive(it)) } } } ?: JsonNull)
            put("calendars", buildJsonArray { for (c in calendars) add(buildJsonObject { put("id", c.id); put("name", c.name); put("visible", c.visible) }) })
            put("from", s.from); put("to", s.to)
            put("heatFromC", s.heatFromC); put("marginMin", s.marginMin)
        }
    }

    private suspend fun setBestTimeSettings(args: JsonObject): JsonElement {
        fun flag(key: String): Boolean? = args[key]?.takeIf { it !is JsonNull }?.let {
            (it as? JsonPrimitive)?.booleanOrNull ?: throw ToolException("$key: true or false")
        }
        fun whole(key: String): Int? = args[key]?.takeIf { it !is JsonNull }?.let { it.intOrNullSafe() ?: throw ToolException("$key: a whole number") }
        // The town is looked up before taking the lock: it goes over the internet.
        val index = whole("place_index")
        val town = args.opt("place")?.trim()
        if (index != null && town.isNullOrEmpty()) throw ToolException("place_index needs place too.")
        val place = if (town.isNullOrEmpty()) null else {
            val found = try { access.findPlaces(town) } catch (e: Exception) {
                if (e is kotlinx.coroutines.CancellationException) throw e
                throw ToolException("Could not search for the town: the phone cannot reach the weather service. Try again later.")
            }
            when {
                found.isEmpty() -> throw ToolException("No town called \"$town\" was found.")
                index != null -> found.getOrNull(index)?.place ?: throw ToolException("place_index: 0–${found.lastIndex}")
                found.size == 1 -> found.single().place
                else -> throw ToolException("Several towns match; call again with place_index: " + found.withIndex().joinToString("; ") { (i, p) -> "$i = ${p.label}" })
            }
        }
        val ids = args["calendar_ids"]?.takeIf { it !is JsonNull }?.let { el ->
            (el as? kotlinx.serialization.json.JsonArray)?.map { (it as? JsonPrimitive)?.contentOrNull?.toLongOrNull() ?: throw ToolException("calendar_ids: a list of ids") }
                ?: throw ToolException("calendar_ids: a list of ids")
        }
        if (!ids.isNullOrEmpty()) {
            val known = access.calendars().map { it.id }
            ids.firstOrNull { it !in known }?.let { throw ToolException("No calendar with id $it on the phone (see get_best_time_settings).") }
        }
        return writeLock.withLock {
            val all = access.notificationSettings()
            var s = all.bestTime
            flag("enabled")?.let { s = s.copy(enabled = it) }
            if (town != null) s = s.copy(place = place)
            flag("weather")?.let { s = s.copy(weather = it) }
            flag("daylight")?.let { s = s.copy(daylight = it) }
            flag("calendar")?.let { s = s.copy(calendar = it) }
            ids?.let { s = s.copy(calendarIds = it.ifEmpty { null }) }
            args.opt("from")?.let { s = s.copy(from = it) }
            args.opt("to")?.let { s = s.copy(to = it) }
            whole("heat_from_c")?.let { s = s.copy(heatFromC = it) }
            whole("margin_min")?.let { s = s.copy(marginMin = it) }
            s.problem()?.let { throw ToolException(it) }
            if (s == all.bestTime) throw ToolException("Nothing changes.")
            access.saveNotificationSettings(all.copy(bestTime = s))
            val shown = bestTimeJson(s)
            buildJsonObject {
                put("ok", true)
                put("settings", shown)
                if (s.calendar && !access.calendarAllowed()) put("note", "The runner still has to allow the calendar on the phone: Settings → Best hour for a run.")
            }
        }
    }

    private suspend fun paceReport(): com.dlaczny.runningrhythms.domain.PaceInsightsReport =
        com.dlaczny.runningrhythms.domain.PaceInsights.evaluate(requirePlan(), access.activities(), access.insightsState(), guard.today(), access.lang, access.athlete(), access.races())

    private suspend fun paceInsights(): JsonElement =
        HostJson.encodeToJsonElement(com.dlaczny.runningrhythms.domain.PaceInsightsReport.serializer(), paceReport())

    private fun paceSource(args: JsonObject): com.dlaczny.runningrhythms.domain.PaceSource = when (val s = args.opt("source")?.lowercase()) {
        "speed" -> com.dlaczny.runningrhythms.domain.PaceSource.SPEED
        "endurance" -> com.dlaczny.runningrhythms.domain.PaceSource.ENDURANCE
        else -> throw ToolException("source: pass speed, endurance or race, not \"$s\".")
    }

    private suspend fun raceOffer() = paceReport().raceOffer ?: throw ToolException("There is no race offer right now (see get_pace_insights).")

    private suspend fun acceptPaceOffer(args: JsonObject): JsonElement = writeLock.withLock {
        val reason = reason(args)
        if (args.opt("source")?.lowercase() == "race") {
            val o = raceOffer()
            val message = try {
                access.acceptRaceOfferByAi(o, "AI: paces updated from the result of \"${o.title}\". Reason: $reason")
            } catch (e: PlanInputException) {
                throw ToolException(e.message ?: "The plan cannot be built.")
            }
            return@withLock buildJsonObject { put("ok", true); put("source", "race"); put("message", message) }
        }
        val offer = try { com.dlaczny.runningrhythms.domain.PaceInsights.offer(paceReport(), paceSource(args)) } catch (e: com.dlaczny.runningrhythms.domain.PaceStateException) { throw ToolException(e.message ?: "No offer.") }
        val message = try {
            access.acceptPaceOfferByAi(offer, "AI: base ${offer.distance.label} time ${com.dlaczny.runningrhythms.domain.Durations.formatDuration(offer.currentTimeSec)} → ${com.dlaczny.runningrhythms.domain.Durations.formatDuration(offer.proposedTimeSec)} (${offer.source.name.lowercase()} paces). Reason: $reason")
        } catch (e: PlanInputException) {
            throw ToolException(e.message ?: "The plan cannot be built.")
        }
        buildJsonObject { put("ok", true); put("source", offer.source.name.lowercase()); put("proposedTimeSec", offer.proposedTimeSec); put("message", message) }
    }

    private suspend fun declinePaceOffer(args: JsonObject): JsonElement = writeLock.withLock {
        if (args.opt("source")?.lowercase() == "race") {
            access.declineRaceOfferByAi(raceOffer())
            return@withLock buildJsonObject { put("ok", true); put("source", "race") }
        }
        val offer = try { com.dlaczny.runningrhythms.domain.PaceInsights.offer(paceReport(), paceSource(args)) } catch (e: com.dlaczny.runningrhythms.domain.PaceStateException) { throw ToolException(e.message ?: "No offer.") }
        val reason = try { com.dlaczny.runningrhythms.domain.PaceInsights.validReason(args.opt("reason")) } catch (e: com.dlaczny.runningrhythms.domain.PaceStateException) { throw ToolException(e.message ?: "Bad reason.") }
        access.declinePaceOfferByAi(offer, reason)
        buildJsonObject { put("ok", true); put("source", offer.source.name.lowercase()); put("reason", reason) }
    }

    private suspend fun regenerateFromActual(args: JsonObject): JsonElement = writeLock.withLock {
        val reason = reason(args)
        val plan = requirePlan()
        val km = args["weekly_km"]?.let { (it as? JsonPrimitive)?.doubleOrNull }
            ?: com.dlaczny.runningrhythms.domain.PlanChecks.check(plan, access.activities(), guard.today(), access.lang).suggestedWeeklyKm
            ?: throw ToolException("No suggestion yet (too few finished weeks). Pass weekly_km.")
        if (km !in 0.0..250.0) throw ToolException("weekly_km: 0–250")
        val keep = when (val m = args.opt("manual_changes")) {
            null, "keep" -> true
            "overwrite" -> false
            else -> throw ToolException("manual_changes: pass keep or overwrite, not \"$m\".")
        }
        val message = try {
            access.regenerateFromActualByAi("AI: plan rebuilt from actual mileage ($km km/week). Reason: $reason", km, keep)
        } catch (e: PlanInputException) {
            throw ToolException(e.message ?: "The plan cannot be built.")
        }
        buildJsonObject { put("ok", true); put("weekly_km", km); put("message", message) }
    }

    private fun recoveryJson(r: com.dlaczny.runningrhythms.domain.RecoveryPeriod) = buildJsonObject {
        put("id", r.id); put("from", r.from); put("severity", r.severity); put("sickDays", r.sickDays)
        put("illnessEnd", r.illnessEnd); put("endsOn", r.end)
        r.note?.let { put("note", it) }
    }

    private suspend fun recoveryInfo(): JsonElement {
        val plan = requirePlan()
        return buildJsonObject { put("periods", buildJsonArray { plan.recovery.orEmpty().forEach { add(recoveryJson(it)) } }) }
    }

    private suspend fun reportIllness(args: JsonObject): JsonElement = writeLock.withLock {
        val plan = requirePlan()
        val today = guard.today()
        val reason = reason(args)
        val severity = str(args, "severity").toIntOrNull() ?: throw ToolException("severity: pass 1, 2 or 3")
        if (severity !in 1..3) throw ToolException("severity: pass 1, 2 or 3")
        val days = args.opt("sick_days")?.toIntOrNull() ?: com.dlaczny.runningrhythms.domain.Recovery.defaultSickDays(severity)
        if (days !in 1..com.dlaczny.runningrhythms.domain.Recovery.MAX_SICK_DAYS) throw ToolException("sick_days: 1 to ${com.dlaczny.runningrhythms.domain.Recovery.MAX_SICK_DAYS}")
        val from = optDate(args, "from") ?: today
        if (from < Dates.addDays(today, -2)) throw ToolException("from: an illness cannot start earlier than two days ago")
        val period = com.dlaczny.runningrhythms.domain.RecoveryPeriod(newId(), from, severity, days, args.opt("note"))
        val r = com.dlaczny.runningrhythms.domain.Recovery.start(plan, period, today, access.lang)
        access.saveByAi(r.plan, "AI: illness severity $severity from $from for $days days, ${r.changed} workouts eased. Reason: $reason")
        buildJsonObject {
            put("ok", true); put("period", recoveryJson(period)); put("workoutsEased", r.changed)
            put("racesInside", buildJsonArray { r.racesInside.forEach { add(summary(it)) } })
            if (r.racesInside.isNotEmpty()) put("note", "A race falls in this period; races are not changed. Consider changing the race plan.")
            if (r.plan.workouts.any { it.eased != null && it.garmin != null }) put("garmin", "Some eased workouts were on the watch: they are updated there automatically.")
        }
    }

    private suspend fun endIllness(args: JsonObject): JsonElement = writeLock.withLock {
        val plan = requirePlan()
        val id = str(args, "id")
        if (plan.recovery.orEmpty().none { it.id == id }) throw ToolException("There is no period with id $id. Use get_recovery.")
        access.saveByAi(com.dlaczny.runningrhythms.domain.Recovery.end(plan, id, guard.today()), "AI: ended illness period. Reason: ${reason(args)}")
        buildJsonObject { put("ok", true) }
    }

    private suspend fun missedWorkouts(): JsonElement {
        val plan = requirePlan()
        val today = guard.today()
        val list = com.dlaczny.runningrhythms.domain.Reschedule.suggestAll(plan, today)
        return buildJsonObject {
            put("today", today)
            put("count", list.size)
            put("missed", buildJsonArray {
                for (s in list) add(buildJsonObject {
                    put("workout", summary(plan.workouts.first { it.id == s.workoutId }))
                    put("suggestion", HostJson.encodeToJsonElement(com.dlaczny.runningrhythms.domain.RescheduleSuggestion.serializer(), s))
                })
            })
            if (list.isEmpty()) put("note", "There are no missed workouts from the last 10 days. If the run is fresh, call refresh_runs first.")
        }
    }

    private suspend fun rescheduleMissed(args: JsonObject): JsonElement = writeLock.withLock {
        val plan = requirePlan()
        val today = guard.today()
        val w = find(plan, str(args, "id"))
        val reason = reason(args)
        val missed = com.dlaczny.runningrhythms.domain.Reschedule.missed(plan, today)
        if (missed.none { it.id == w.id }) throw ToolException("Workout \"${w.title}\" (${w.date}) is not missed. Use get_missed_workouts.")
        when (val action = str(args, "action")) {
            "skip" -> {
                val skipped = w.copy(skipped = "skipped")
                save(plan, plan.workouts.map { if (it.id == w.id) skipped else it }, "Marked workout ${w.date} \"${w.title}\" as skipped", reason)
                buildJsonObject { put("ok", true); put("workout", summary(skipped)) }
            }
            "move" -> {
                val suggestion = com.dlaczny.runningrhythms.domain.Reschedule.suggest(plan, w, today)
                val target = args.opt("date") ?: suggestion.newDate
                    ?: throw ToolException("No free day to move it to: ${suggestion.reason} Pass date or use action=skip.")
                guard.whyBadTarget(target)?.let { throw ToolException(it) }
                if (plan.workouts.any { it.date == target && it.id != w.id }) throw ToolException("There is already a workout on $target. Pick a free day.")
                val moved = w.movedTo(target)
                save(plan, plan.workouts.map { if (it.id == w.id) moved else it }, "Moved missed workout \"${w.title}\" from ${w.date} to $target", reason)
                buildJsonObject {
                    put("ok", true); put("workout", summary(moved))
                    garminNote(listOf(w))?.let { put("note", it) }
                }
            }
            else -> throw ToolException("action: pass move or skip, not \"$action\".")
        }
    }

    private suspend fun syncRuns(): JsonElement = writeLock.withLock {
        val message = try {
            access.syncRuns()
        } catch (e: ToolException) {
            throw e
        } catch (e: Exception) {
            throw ToolException("Could not download runs from Garmin: ${e.message ?: e::class.simpleName}")
        }
        buildJsonObject { put("ok", true); put("message", message) }
    }

    private suspend fun listChanges(args: JsonObject): JsonElement {
        val limit = (args["limit"]?.intOrNullSafe() ?: 20).coerceIn(1, 100)
        return buildJsonArray {
            for (c in access.changes(limit, args["with_diff"]?.let { (it as? JsonPrimitive)?.booleanOrNull } ?: true)) add(buildJsonObject {
                put("id", c.id); put("at", c.at); put("author", c.author); put("summary", c.summary); put("undone", c.undone)
                if (c.diff.isNotEmpty()) putJsonArray("diff") { c.diff.forEach { add(JsonPrimitive(it)) } }
            })
        }
    }

    // ---------- writing ----------

    private suspend fun updateWorkout(args: JsonObject): JsonElement = writeLock.withLock {
        val plan = requirePlan()
        val old = find(plan, str(args, "id"))
        val reason = reason(args)
        editLock(old)?.let { throw ToolException(it) }
        var w = old
        args.opt("title")?.let { w = w.copy(title = it.also { t -> if (t.isBlank()) throw ToolException("title must not be empty") }) }
        args.opt("description")?.let { w = w.copy(description = it) }
        args["type"]?.takeIf { it !is JsonNull }?.let {
            if (old.raceId != null) throw ToolException("A race's type cannot be changed.")
            w = w.copy(type = parseType(it))
        }
        args["steps"]?.takeIf { it !is JsonNull }?.let {
            if (old.raceId != null) throw ToolException("A race's steps cannot be changed.")
            w = Generator.remeasure(w.copy(steps = parseSteps(it)), plan.paces)
        }
        if (w == old) throw ToolException("Nothing changes: pass title, description, type or steps.")
        w = w.copy(manual = true)
        save(plan, plan.workouts.map { if (it.id == old.id) w else it }, "Changed workout ${old.date} \"${old.title}\"", reason)
        changed(w, old)
    }

    private suspend fun setWorkoutNote(args: JsonObject): JsonElement = writeLock.withLock {
        val plan = requirePlan()
        val old = find(plan, str(args, "id"))
        val reason = reason(args)
        editLock(old)?.let { throw ToolException(it) }
        val text = (args["note"] as? JsonPrimitive)?.contentOrNull ?: throw ToolException("Missing field note")
        val note = text.trim().takeIf { it.isNotEmpty() }
        if (note != null && note.length > MAX_NOTE) throw ToolException("The note is too long: ${note.length} characters, the limit is $MAX_NOTE.")
        if (note == old.note) throw ToolException("Nothing changes: the workout already has this note.")
        val w = old.copy(note = note)
        save(plan, plan.workouts.map { if (it.id == old.id) w else it }, (if (note == null) "Cleared note on" else "Note on") + " workout ${old.date} \"${old.title}\"", reason)
        buildJsonObject { put("ok", true); put("workout", summary(w)) }
    }

    /** The plan as PDF bytes (also served raw at GET /api/plan.pdf). */
    suspend fun planPdf(from: String?, to: String?): ByteArray {
        requirePlan()
        from?.let { checkDate(it, "from") }
        to?.let { checkDate(it, "to") }
        if (from != null && to != null && to < from) throw ToolException("to must not be before from.")
        return access.planPdf(from, to) ?: throw ToolException("This device cannot make a PDF.")
    }

    private suspend fun exportPlanPdf(args: JsonObject): JsonElement {
        val plan = requirePlan()
        val from = optDate(args, "from")
        val to = optDate(args, "to")
        val bytes = planPdf(from, to)
        return buildJsonObject {
            put("ok", true)
            put("filename", "running-rhythms-plan-${from ?: plan.workouts.minOfOrNull { it.date } ?: guard.today()}.pdf")
            put("mimeType", "application/pdf")
            put("bytes", bytes.size)
            put("base64", java.util.Base64.getEncoder().encodeToString(bytes))
        }
    }

    private suspend fun listAlternatives(args: JsonObject): JsonElement {
        val plan = requirePlan()
        val w = find(plan, str(args, "id"))
        val lock = editLock(w)
        val o = if (lock != null) null else Alternatives.options(w, plan.paces, plan.profile.longRunDay, access.lang)
        return buildJsonObject {
            put("workout", summary(w))
            put("replaceAllowed", o?.replaceAllowed ?: false)
            (lock ?: o?.note)?.let { put("note", it) }
            put("alternatives", buildJsonArray {
                for (a in o?.alternatives.orEmpty()) add(buildJsonObject {
                    put("id", a.id)
                    put("kind", a.kind.name.lowercase())
                    put("label", a.label)
                    put("workout", summary(a.workout))
                    put("title", a.workout.title)
                    put("description", a.workout.description)
                    putHill(a.workout, plan)
                    put("steps", HostJson.encodeToJsonElement(ListSerializer(StepSerializer), a.workout.steps))
                })
            })
        }
    }

    private suspend fun applyAlternative(args: JsonObject): JsonElement = writeLock.withLock {
        val plan = requirePlan()
        val w = find(plan, str(args, "id"))
        val reason = reason(args)
        editLock(w)?.let { throw ToolException(it) }
        if (w.raceId != null) throw ToolException("A race cannot be replaced.")
        val key = str(args, "alternative")
        val alt = Alternatives.find(w, plan.paces, key, plan.profile.longRunDay, access.lang)
            ?: throw ToolException("This workout has no alternative \"$key\". Use list_workout_alternatives.")
        val swapped = alt.workout.copy(manual = true)
        save(plan, plan.workouts.map { if (it.id == w.id) swapped else it }, "Replaced workout ${w.date} \"${w.title}\" → \"${alt.workout.title}\" (${alt.label})", reason)
        changed(swapped, w)
    }

    private suspend fun moveWorkout(args: JsonObject): JsonElement = writeLock.withLock {
        val plan = requirePlan()
        val w = find(plan, str(args, "id"))
        val date = date(args, "date")
        val reason = reason(args)
        editLock(w)?.let { throw ToolException(it) }
        if (w.raceId != null) throw ToolException("A race cannot be moved. Change the race date with save_race, then regenerate_plan.")
        guard.whyBadTarget(date)?.let { throw ToolException(it) }
        if (date == w.date) throw ToolException("The workout is already on that day.")
        val moved = w.movedTo(date)
        save(plan, plan.workouts.map { if (it.id == w.id) moved else it }, "Moved \"${w.title}\" from ${w.date} to $date", reason)
        changed(moved, w)
    }

    private suspend fun swapWorkouts(args: JsonObject): JsonElement = writeLock.withLock {
        val plan = requirePlan()
        val a = find(plan, str(args, "id_a"))
        val b = find(plan, str(args, "id_b"))
        val reason = reason(args)
        if (a.id == b.id) throw ToolException("That is the same workout.")
        for (w in listOf(a, b)) {
            editLock(w)?.let { throw ToolException(it) }
            if (w.raceId != null) throw ToolException("A race cannot be moved.")
        }
        val na = a.movedTo(b.date)
        val nb = b.movedTo(a.date)
        save(
            plan, plan.workouts.map { if (it.id == a.id) na else if (it.id == b.id) nb else it },
            "Swapped \"${a.title}\" (${a.date}) with \"${b.title}\" (${b.date})", reason,
        )
        buildJsonObject { put("ok", true); put("a", summary(na)); put("b", summary(nb)); garminNote(listOf(a, b))?.let { put("note", it) } }
    }

    private suspend fun addWorkout(args: JsonObject): JsonElement = writeLock.withLock {
        val plan = requirePlan()
        val date = date(args, "date")
        val reason = reason(args)
        guard.whyBadTarget(date)?.let { throw ToolException(it) }
        val type = parseType(args["type"] ?: throw ToolException("Missing field type"))
        val title = str(args, "title").ifBlank { throw ToolException("title must not be empty") }
        val steps = parseSteps(args["steps"] ?: throw ToolException("Missing field steps"))
        val w = Generator.remeasure(
            Workout(newId(), date, type, title, args.opt("description").orEmpty(), steps, 0.0, 0.0, manual = true), plan.paces,
        )
        save(plan, (plan.workouts + w).sortedBy { it.date }, "Added workout $date \"$title\"", reason)
        buildJsonObject { put("ok", true); put("workout", summary(w)) }
    }

    private suspend fun removeWorkout(args: JsonObject): JsonElement = writeLock.withLock {
        val plan = requirePlan()
        val w = find(plan, str(args, "id"))
        val reason = reason(args)
        editLock(w)?.let { throw ToolException(it) }
        if (w.raceId != null) throw ToolException("A race is not removed as a workout: use delete_race, then regenerate_plan.")
        save(plan, plan.workouts.filterNot { it.id == w.id }, "Removed workout ${w.date} \"${w.title}\"", reason)
        buildJsonObject { put("ok", true); put("removed", w.id); garminNote(listOf(w))?.let { put("note", it) } }
    }

    private suspend fun propose(args: JsonObject): JsonElement {
        val p = proposals.add(str(args, "title").trim().ifEmpty { throw ToolException("title must not be empty") }, str(args, "details"))
        return buildJsonObject {
            put("ok", true)
            put("proposalId", p.id)
            put("note", "The proposal is waiting on the phone screen. Nothing in the plan has changed.")
        }
    }

    private fun getGuide(args: JsonObject): JsonElement {
        val id = args.opt("section")
        val list = if (id == null) Guide.sections(access.lang) else listOf(Guide.sections(access.lang).firstOrNull { it.id == id } ?: throw ToolException("There is no section $id. Available: ${Guide.sections(access.lang).joinToString { it.id }}"))
        return buildJsonArray {
            for (s in list) add(buildJsonObject {
                put("id", s.id); put("title", s.title); put("summary", s.summary)
                putJsonArray("body") { s.body.forEach { add(JsonPrimitive(it)) } }
            })
        }
    }

    // ---------- races ----------

    private fun raceJson(r: Race, outside: Set<String>, today: String) = buildJsonObject {
        put("id", r.id)
        r.name?.let { put("name", it) }
        put("date", r.date)
        put("weekday", WEEKDAYS[Dates.weekday(r.date)])
        put("distance", HostJson.encodeToJsonElement(RaceDistance.serializer(), r.distance))
        put("kind", if (r.priority == RacePriority.A) "target" else "training")
        r.goalTimeSec?.let { put("goalTime", Durations.formatDuration(it)); put("goalTimeSec", it) }
        put("past", r.date < today)
        if (r.id in outside) put("outsidePlan", true)
    }

    private suspend fun outdated(races: List<Race>): Boolean {
        val plan = access.plan() ?: return false
        return plan.hasOldRules || Replan.races(plan, races, guard.today()).first.toSet() != plan.profile.races.toSet()
    }

    private suspend fun getRaces(): JsonElement {
        val races = access.races()
        val today = guard.today()
        val outside = Replan.races(access.plan(), races, today).second.map { it.id }.toSet()
        return buildJsonObject {
            put("today", today)
            put("planOutdated", outdated(races))
            put("races", buildJsonArray { races.sortedBy { it.date }.forEach { add(raceJson(it, outside, today)) } })
        }
    }

    private fun parseGoal(s: String): Double? {
        if (s.isBlank()) return null
        val parts = s.trim().split(":").map { it.toIntOrNull() ?: throw ToolException("goal_time: bad format \"$s\", expected H:MM:SS or MM:SS") }
        val sec = when (parts.size) {
            3 -> parts[0] * 3600 + parts[1] * 60 + parts[2]
            2 -> parts[0] * 60 + parts[1]
            else -> throw ToolException("goal_time: bad format \"$s\", expected H:MM:SS or MM:SS")
        }
        if (sec <= 0 || sec > 10 * 3600) throw ToolException("goal_time out of range")
        return sec.toDouble()
    }

    private suspend fun saveRace(args: JsonObject): JsonElement = writeLock.withLock {
        val reason = reason(args)
        val races = access.races()
        val id = args.opt("id")
        val before = id?.let { i -> races.firstOrNull { it.id == i } ?: throw ToolException("There is no race with id $i. Use get_races.") }
        val date = optDate(args, "date") ?: before?.date ?: throw ToolException("Missing field date")
        val distance = args.opt("distance")?.let { d ->
            try {
                HostJson.decodeFromJsonElement(RaceDistance.serializer(), JsonPrimitive(d))
            } catch (e: Exception) {
                throw ToolException("distance: allowed values are 5k, 10k, half, marathon")
            }
        } ?: before?.distance ?: throw ToolException("Missing field distance")
        val priority = when (args.opt("kind")) {
            null -> before?.priority ?: RacePriority.A
            "target" -> RacePriority.A
            "training" -> RacePriority.B
            else -> throw ToolException("kind: allowed values are target or training")
        }
        val goal = if (args.containsKey("goal_time")) parseGoal(args.opt("goal_time").orEmpty()) else before?.goalTimeSec
        val name = if (args.containsKey("name")) args.opt("name")?.trim()?.ifEmpty { null } else before?.name
        if (date < guard.today() && (before == null || before.date != date)) throw ToolException("The date $date is in the past.")
        val race = Race(id ?: newId(), name, date, distance, if (priority == RacePriority.A) goal else null, priority)
        races.firstOrNull { it.id != race.id && Dates.mondayOf(it.date) == Dates.mondayOf(date) }?.let {
            throw ToolException("There is already a race this week: ${it.name ?: it.distance.label} (${it.date}). The plan allows one race per week.")
        }
        val list = races.filter { it.id != race.id } + race
        access.saveRacesByAi(list, "AI: ${if (before == null) "added" else "changed"} race ${race.name ?: race.distance.label} ${race.date}. Reason: $reason")
        buildJsonObject {
            put("ok", true)
            put("race", raceJson(race, emptySet(), guard.today()))
            put("planOutdated", outdated(list))
            put("note", "The plan changes only after regenerate_plan.")
        }
    }

    private suspend fun deleteRace(args: JsonObject): JsonElement = writeLock.withLock {
        val reason = reason(args)
        val id = str(args, "id")
        val races = access.races()
        val r = races.firstOrNull { it.id == id } ?: throw ToolException("There is no race with id $id. Use get_races.")
        val list = races.filter { it.id != id }
        access.saveRacesByAi(list, "AI: removed race ${r.name ?: r.distance.label} ${r.date}. Reason: $reason")
        buildJsonObject { put("ok", true); put("planOutdated", outdated(list)) }
    }

    // ---------- shoes ----------

    private suspend fun shoeJson(sh: com.dlaczny.runningrhythms.domain.Shoe, d: com.dlaczny.runningrhythms.domain.ShoeData, runs: List<com.dlaczny.runningrhythms.domain.Activity>): JsonObject {
        val forecast = d.forecast(sh, runs, access.plan(), guard.today())
        return shoeJson(sh, d, runs, forecast)
    }

    private fun shoeJson(sh: com.dlaczny.runningrhythms.domain.Shoe, d: com.dlaczny.runningrhythms.domain.ShoeData, runs: List<com.dlaczny.runningrhythms.domain.Activity>, forecast: com.dlaczny.runningrhythms.domain.ShoeForecast?) = buildJsonObject {
        put("id", sh.id)
        put("name", sh.name)
        sh.brand?.let { put("brand", it) }
        sh.notes?.let { put("notes", it) }
        val km = Math.round(d.km(sh, runs) * 10) / 10.0
        put("km", km)
        put("startKm", sh.startKm)
        put("assignedRuns", d.runShoes.count { it.value == sh.id })
        sh.retireAtKm?.let { put("retireAtKm", it); put("kmLeft", Math.round((it - km) * 10) / 10.0) }
        put("retired", sh.retired)
        forecast?.let { f ->
            fun r1(x: Double) = Math.round(x * 10) / 10.0
            putJsonObject("forecast") {
                put("km", r1(f.km)); put("unrecordedKm", r1(f.unrecordedKm)); put("kmLeft", r1(f.kmLeft)); put("plannedKm", r1(f.plannedKm))
                f.replaceDate?.let { put("replaceDate", it) }
                f.planEnd?.let { put("planEnd", it) }
                put("status", when {
                    f.worn -> "limit_reached"
                    f.replaceDate != null -> "date_known"
                    f.plannedKm > 0 -> "not_within_plan"
                    else -> "no_planned_runs"
                })
            }
        }
        d.recommendations.firstOrNull { it.shoeId == sh.id }?.let { r ->
            putJsonObject("recommendation") {
                put("runTypes", buildJsonArray { if (r.types.isEmpty()) add(JsonPrimitive("all")) else r.types.forEach { add(HostJson.encodeToJsonElement(WorkoutType.serializer(), it)) } })
                put("reason", r.reason)
            }
        }
    }

    private suspend fun getShoes(): JsonElement {
        val d = access.shoes()
        val runs = access.activities()
        return buildJsonObject {
            put("shoes", buildJsonArray { d.shoes.forEach { add(shoeJson(it, d, runs)) } })
            put("unassignedRuns", buildJsonArray {
                runs.filter { it.id.toString() !in d.runShoes }.sortedByDescending { it.startLocal }.take(15).forEach { a ->
                    add(buildJsonObject { put("id", a.id); put("date", a.date); put("name", a.name); put("km", Math.round(a.distanceM / 100.0) / 10.0) })
                }
            })
            if (d.shoes.isEmpty()) put("note", "No shoes yet. Add them with save_shoe.")
        }
    }

    private fun optNumber(args: JsonObject, key: String): Double? = args.opt(key)?.let {
        it.toDoubleOrNull()?.takeIf { v -> v >= 0 && v < 100_000 } ?: throw ToolException("$key: a number from 0 up")
    }

    private suspend fun saveShoe(args: JsonObject): JsonElement = writeLock.withLock {
        val reason = reason(args)
        val d = access.shoes()
        val id = args.opt("id")
        val before = id?.let { i -> d.shoes.firstOrNull { it.id == i } ?: throw ToolException("There is no shoe with id $i. Use get_shoes.") }
        val name = (if (args.containsKey("name")) args.opt("name")?.trim() else before?.name)?.ifEmpty { null } ?: throw ToolException("Missing field name")
        fun text(key: String, old: String?) = if (args.containsKey(key)) args.opt(key)?.trim()?.ifEmpty { null }?.take(500) else old
        val shoe = com.dlaczny.runningrhythms.domain.Shoe(
            id = id ?: newId(),
            name = name.take(80),
            brand = text("brand", before?.brand)?.take(80),
            notes = text("notes", before?.notes),
            startKm = optNumber(args, "start_km") ?: before?.startKm ?: 0.0,
            retireAtKm = if (args.containsKey("retire_at_km")) optNumber(args, "retire_at_km")?.takeIf { it > 0 } else before?.retireAtKm,
            retired = (args["retired"] as? JsonPrimitive)?.booleanOrNull ?: before?.retired ?: false,
        )
        val next = d.copy(shoes = if (before == null) d.shoes + shoe else d.shoes.map { if (it.id == shoe.id) shoe else it })
        access.saveShoesByAi(next, "AI: ${if (before == null) "added" else "changed"} shoes ${shoe.name}. Reason: $reason")
        val runs = access.activities()
        buildJsonObject { put("ok", true); put("shoe", shoeJson(shoe, next, runs)) }
    }

    private suspend fun deleteShoe(args: JsonObject): JsonElement = writeLock.withLock {
        val reason = reason(args)
        val id = str(args, "id")
        val d = access.shoes()
        val shoe = d.shoes.firstOrNull { it.id == id } ?: throw ToolException("There is no shoe with id $id. Use get_shoes.")
        access.saveShoesByAi(d.without(id), "AI: removed shoes ${shoe.name}. Reason: $reason")
        buildJsonObject { put("ok", true) }
    }

    private suspend fun setShoeRecommendation(args: JsonObject): JsonElement = writeLock.withLock {
        val reason = reason(args)
        val shoeId = str(args, "shoe_id")
        val d = access.shoes()
        val shoe = d.shoes.firstOrNull { it.id == shoeId } ?: throw ToolException("There is no shoe with id $shoeId. Use get_shoes.")
        val others = d.recommendations.filter { it.shoeId != shoeId }
        val remove = (args["remove"] as? JsonPrimitive)?.booleanOrNull == true
        val rec = if (remove) null else {
            val types = (args["run_types"] as? JsonArray)?.map { e ->
                val t = (e as? JsonPrimitive)?.contentOrNull ?: throw ToolException("run_types: strings")
                when (t) { "all" -> null; "race" -> WorkoutType.RACE; else -> parseType(e) }
            }.orEmpty()
            com.dlaczny.runningrhythms.domain.ShoeRecommendation(shoeId, if (null in types) emptyList() else types.filterNotNull().distinct(), reason)
        }
        val next = d.copy(recommendations = others + listOfNotNull(rec))
        access.saveShoesByAi(next, "AI: ${if (remove) "removed" else "set"} recommendation for shoes ${shoe.name}. Reason: $reason")
        buildJsonObject { put("ok", true); put("shoe", shoeJson(shoe, next, access.activities())) }
    }

    private suspend fun setRunShoe(args: JsonObject): JsonElement = writeLock.withLock {
        val reason = reason(args)
        val shoeId = args.opt("shoe_id").orEmpty()
        val d = access.shoes()
        val shoe = if (shoeId.isEmpty()) null else d.shoes.firstOrNull { it.id == shoeId } ?: throw ToolException("There is no shoe with id $shoeId. Use get_shoes.")
        val runs = access.activities()
        val ids = (args["activity_ids"] as? JsonArray)?.map { it.intOrNullSafe()?.toLong() ?: (it as? JsonPrimitive)?.contentOrNull?.toLongOrNull() ?: throw ToolException("activity_ids: integers") }.orEmpty()
        val from = optDate(args, "from")
        val to = optDate(args, "to")
        if ((from == null) != (to == null)) throw ToolException("Pass both from and to.")
        if (ids.isEmpty() && from == null) throw ToolException("Pass activity_ids or from and to.")
        val known = runs.map { it.id }.toSet()
        ids.firstOrNull { it !in known }?.let { throw ToolException("There is no run with id $it.") }
        val chosen = (ids + if (from != null && to != null) runs.filter { it.date in from..to }.map { it.id } else emptyList()).map { it.toString() }.toSet()
        if (chosen.isEmpty()) throw ToolException("No runs in that range.")
        val map = if (shoe == null) d.runShoes - chosen else d.runShoes + chosen.associateWith { shoe.id }
        val next = d.copy(runShoes = map)
        access.saveShoesByAi(next, "AI: ${if (shoe == null) "cleared shoes of ${chosen.size} runs" else "${chosen.size} runs in shoes ${shoe.name}"}. Reason: $reason")
        buildJsonObject { put("ok", true); put("runs", chosen.size); shoe?.let { put("shoe", shoeJson(it, next, runs)) } }
    }

    private suspend fun regenerate(args: JsonObject): JsonElement = writeLock.withLock {
        val reason = reason(args)
        requirePlan()
        val message = try {
            val keep = when (val m = args.opt("manual_changes")) {
                null, "keep" -> true
                "overwrite" -> false
                else -> throw ToolException("manual_changes: pass keep or overwrite, not \"$m\".")
            }
            access.regenerateByAi("AI: plan regenerated. Reason: $reason", keep)
        } catch (e: PlanInputException) {
            throw ToolException(e.message ?: "The plan cannot be built.")
        }
        buildJsonObject { put("ok", true); put("message", message) }
    }

    private suspend fun watchStatus(): JsonElement {
        val plan = requirePlan()
        val s = access.watchSettings()
        val today = guard.today()
        return buildJsonObject {
            put("signedIn", access.garminConnected())
            put("autoSend", s.autoSend); put("days", s.days)
            put("removalsLeft", access.watchRemovalsLeft())
            put("workouts", buildJsonArray {
                plan.workouts.filter { it.date >= today && it.date < Dates.addDays(today, WatchSettings.MAX_DAYS) && it.completedActivityId == null && it.skipped == null }.sortedBy { it.date }.forEach { w ->
                    add(buildJsonObject { put("id", w.id); put("date", w.date); put("title", w.title); put("state", Watch.state(w).name.lowercase()) })
                }
            })
        }
    }

    private suspend fun requireGarmin() {
        if (!access.garminConnected()) throw ToolException("The runner is not signed in to Garmin. Only the runner can sign in (Settings → Garmin in the app).")
    }

    private fun days(args: JsonObject): Int? = args["days"]?.takeIf { it !is JsonNull }?.let { e ->
        e.intOrNullSafe()?.takeIf { it in 1..WatchSettings.MAX_DAYS } ?: throw ToolException("days: 1 to ${WatchSettings.MAX_DAYS}")
    }

    private suspend fun sendToWatch(args: JsonObject): JsonElement = writeLock.withLock {
        requireGarmin()
        val plan = requirePlan()
        val ids = args["ids"]?.takeIf { it !is JsonNull }?.let { e ->
            (e as? JsonArray ?: throw ToolException("ids: a list of workout ids")).map { (it as? JsonPrimitive)?.contentOrNull ?: throw ToolException("ids: a list of workout ids") }
        }.orEmpty()
        for (id in ids) {
            val w = find(plan, id)
            editLock(w)?.let { throw ToolException(it) }
            if (w.skipped != null) throw ToolException("Workout \"${w.title}\" (${w.date}) is skipped.")
        }
        val n = days(args) ?: if (ids.isEmpty()) WatchSettings.DEFAULT_DAYS else null
        val sent = garmin { access.sendToWatch(ids, n?.let { Dates.addDays(guard.today(), it - 1) }) }
        buildJsonObject { put("ok", true); put("sent", sent) }
    }

    private suspend fun removeFromWatch(args: JsonObject): JsonElement = writeLock.withLock {
        requireGarmin()
        val w = find(requirePlan(), str(args, "id"))
        editLock(w)?.let { throw ToolException(it) }
        if (w.garmin == null) throw ToolException("Workout \"${w.title}\" (${w.date}) is not on the watch.")
        garmin { access.removeFromWatch(w.id) }
        buildJsonObject { put("ok", true) }
    }

    private suspend fun <T> garmin(work: suspend () -> T): T = try {
        work()
    } catch (e: ToolException) {
        throw e
    } catch (e: kotlinx.coroutines.CancellationException) {
        throw e
    } catch (e: Exception) {
        throw ToolException("Garmin: ${e.message ?: e::class.simpleName}")
    }

    private suspend fun setWatchSettings(args: JsonObject): JsonElement = writeLock.withLock {
        val old = access.watchSettings()
        val on = args["auto_send"]?.takeIf { it !is JsonNull }?.let { (it as? JsonPrimitive)?.booleanOrNull ?: throw ToolException("auto_send: true or false") }
        val s = WatchSettings(on ?: old.autoSend, days(args) ?: old.days)
        if (s == old) throw ToolException("Nothing changes: pass auto_send or days.")
        access.saveWatchSettings(s)
        buildJsonObject { put("ok", true); put("autoSend", s.autoSend); put("days", s.days) }
    }

    /** The backup file's text (also served raw at GET /api/backup). */
    suspend fun backup(): String = access.exportBackup()

    private suspend fun importBackup(args: JsonObject): JsonElement = writeLock.withLock {
        val reason = reason(args)
        // The file may come as text or, from some clients, as the JSON itself.
        val text = (args["backup"] as? JsonObject)?.toString() ?: str(args, "backup")
        access.importBackupByAi(text, "AI: backup restored. Reason: $reason")
        buildJsonObject { put("ok", true) }
    }

    private suspend fun getAthlete(): JsonElement =
        access.athlete()?.let { HostJson.encodeToJsonElement(Athlete.serializer(), it) }
            ?: buildJsonObject { put("note", "No Garmin data. The runner can download it in the app (Settings → Heart rate zones, or the wizard).") }

    private suspend fun undoChange(args: JsonObject): JsonElement = writeLock.withLock {
        val id = args["id"]?.intOrNullSafe()?.toLong() ?: throw ToolException("Missing field id")
        val all = access.changes(1000)
        val entry = all.firstOrNull { it.id == id } ?: throw ToolException("There is no entry $id. Use list_changes.")
        if (entry.undone) throw ToolException("That entry is already undone.")
        val later = all.filter { it.id > id && !it.undone }
        access.undo(id)
        buildJsonObject {
            put("ok", true); put("undone", entry.summary)
            putJsonArray("alsoUndone") { later.forEach { add(JsonPrimitive(it.summary)) } }
            put("note", "Workouts on the watch are updated automatically.")
        }
    }

    private suspend fun updateSettings(args: JsonObject): JsonElement = writeLock.withLock {
        val reason = reason(args)
        val old = requirePlan().profile
        fun days(key: String): List<Int>? = args[key]?.takeIf { it !is JsonNull }?.let { el ->
            val arr = el as? kotlinx.serialization.json.JsonArray ?: throw ToolException("$key: a list of numbers 0–6")
            arr.map { (it as? JsonPrimitive)?.intOrNull?.takeIf { d -> d in 0..6 } ?: throw ToolException("$key: days are numbers 0–6") }.distinct().sorted()
        }
        var p = old
        days("run_days")?.let { p = p.copy(runDays = it) }
        args["long_run_day"]?.intOrNullSafe()?.let { if (it !in 0..6) throw ToolException("long_run_day: 0–6"); p = p.copy(longRunDay = it) }
        days("alt_run_days")?.let { p = p.copy(altRunDays = it.ifEmpty { null }) }
        args.opt("level")?.let {
            p = p.copy(level = when (it) { "beginner" -> Level.BEGINNER; "intermediate" -> Level.INTERMEDIATE; "advanced" -> Level.ADVANCED; else -> throw ToolException("level: beginner, intermediate or advanced") })
        }
        args["current_weekly_km"]?.let { (it as? JsonPrimitive)?.doubleOrNull }?.let { if (it !in 0.0..250.0) throw ToolException("current_weekly_km: 0–250"); p = p.copy(currentWeeklyKm = it) }
        args["longest_recent_run_km"]?.let { (it as? JsonPrimitive)?.doubleOrNull }?.let { if (it !in 0.0..60.0) throw ToolException("longest_recent_run_km: 0–60"); p = p.copy(longestRecentRunKm = it) }
        val rKm = args["current_result_km"]?.let { (it as? JsonPrimitive)?.doubleOrNull }
        val rTime = args.opt("current_result_time")
        if ((rKm == null) != (rTime == null)) throw ToolException("Pass current_result_km and current_result_time together.")
        if (rKm != null && rTime != null) {
            if (listOf(5.0, 10.0, 21.0975, 42.195).none { kotlin.math.abs(it - rKm) < 0.01 }) throw ToolException("current_result_km: 5, 10, 21.0975 or 42.195")
            p = p.copy(recentRace = com.dlaczny.runningrhythms.domain.RecentRace(rKm, parseGoal(rTime) ?: throw ToolException("current_result_time: H:MM:SS")))
        }
        args["time_off"]?.takeIf { it !is JsonNull }?.let { el ->
            val arr = el as? kotlinx.serialization.json.JsonArray ?: throw ToolException("time_off: a list")
            p = p.copy(timeOff = arr.map { item ->
                val o = item as? JsonObject ?: throw ToolException("time_off: objects {from, to}")
                val from = optDate(o, "from") ?: throw ToolException("time_off: missing from")
                val to = optDate(o, "to") ?: throw ToolException("time_off: missing to")
                if (to < from) throw ToolException("time_off: to is before from")
                com.dlaczny.runningrhythms.domain.TimeOff(newId(), from, to, o.opt("label"))
            }.ifEmpty { null })
        }
        if (p.runDays.size !in 2..7) throw ToolException("run_days: 2 to 7 days")
        if (p.longRunDay !in p.runDays) throw ToolException("The long run day (${WEEKDAYS[p.longRunDay]}) must be in run_days.")
        p.altRunDays?.let { alt -> if (alt.size !in 2..7 || p.longRunDay !in alt) throw ToolException("alt_run_days: 2–7 days including the long run day") }
        if (p == old) throw ToolException("Nothing changes.")
        val msg = access.updateProfileByAi(p, "AI: training settings changed. Reason: $reason")
        buildJsonObject { put("ok", true); put("message", msg); put("profile", HostJson.encodeToJsonElement(com.dlaczny.runningrhythms.domain.Profile.serializer(), access.plan()?.profile ?: p)) }
    }

    private suspend fun save(plan: Plan, workouts: List<Workout>, what: String, reason: String) {
        access.saveByAi(plan.copy(workouts = workouts), "AI: $what. Reason: $reason")
    }

    private fun changed(now: Workout, before: Workout) = buildJsonObject {
        put("ok", true)
        put("workout", summary(now))
        garminNote(listOf(before))?.let { put("note", it) }
    }

    private fun garminNote(ws: List<Workout>): String? =
        if (ws.any { it.garmin != null }) "The copy on the watch is updated automatically within a minute or so, when the phone is online and signed in to Garmin." else null

    // ---------- checks and parsing ----------

    private fun editLock(w: Workout): String? = guard.whyLocked(w)

    private fun find(plan: Plan, id: String): Workout =
        plan.workouts.firstOrNull { it.id == id } ?: throw ToolException("There is no workout with id $id. Use get_workouts.")

    private fun str(args: JsonObject, key: String): String =
        (args[key] as? JsonPrimitive)?.contentOrNull ?: throw ToolException("Missing field $key")

    private fun JsonObject.opt(key: String): String? = (this[key] as? JsonPrimitive)?.takeIf { it !is JsonNull }?.contentOrNull

    private fun reason(args: JsonObject): String =
        str(args, "reason").trim().ifEmpty { throw ToolException("reason must not be empty: give a short reason for the change.") }.take(300)

    private fun date(args: JsonObject, key: String): String = checkDate(str(args, key), key)

    private fun optDate(args: JsonObject, key: String): String? = args.opt(key)?.let { checkDate(it, key) }

    private fun checkDate(s: String, key: String): String = try {
        Dates.parse(s).toString()
    } catch (e: Exception) {
        throw ToolException("Field $key: bad date \"$s\", expected YYYY-MM-DD")
    }

    private fun parseType(e: JsonElement): WorkoutType {
        val t = (e as? JsonPrimitive)?.contentOrNull ?: throw ToolException("type must be a string")
        val type = try {
            HostJson.decodeFromJsonElement(WorkoutType.serializer(), JsonPrimitive(t))
        } catch (e: Exception) {
            throw ToolException("Unknown type \"$t\". Allowed: easy, long, tempo, intervals, hills, progression, fartlek, time_trial, custom.")
        }
        if (type == WorkoutType.RACE) throw ToolException("A race cannot be added or set by the AI.")
        return type
    }

    private fun parseSteps(e: JsonElement): List<Step> {
        val array = e as? JsonArray ?: throw ToolException("steps must be an array")
        val steps = try {
            HostJson.decodeFromJsonElement(ListSerializer(com.dlaczny.runningrhythms.domain.StepSerializer), array)
        } catch (ex: Exception) {
            throw ToolException("Cannot understand the steps: ${ex.message?.take(200)}. The format is described in the tool schema.")
        }
        if (steps.isEmpty()) throw ToolException("steps must not be empty")
        for (s in steps) checkStep(s, repeated = false)
        return steps
    }

    private fun checkStep(s: Step, repeated: Boolean) {
        when (s) {
            is RepeatStep -> {
                if (repeated) throw ToolException("Repeats cannot be nested.")
                if (s.times !in 1..50) throw ToolException("times must be from 1 to 50")
                if (s.steps.isEmpty()) throw ToolException("Repeat without steps")
                s.steps.forEach { checkStep(it, true) }
            }
            is SimpleStep -> {
                val sized = listOfNotNull(s.distanceM, s.timeSec)
                if (sized.size != 1 || sized.single() <= 0.0 || sized.single() > 1_000_000.0) {
                    throw ToolException("Each step must have exactly one of: distanceM (m) or timeSec (s), greater than zero.")
                }
            }
        }
    }

    private fun JsonElement.intOrNullSafe(): Int? = (this as? JsonPrimitive)?.let { it.intOrNull ?: it.contentOrNull?.toIntOrNull() }

    // ---------- schema helpers ----------

    private fun read(name: String, description: String, schema: JsonObject, run: suspend (JsonObject) -> JsonElement) =
        Tool(name, description, schema, true, run)

    private fun write(name: String, description: String, schema: JsonObject, run: suspend (JsonObject) -> JsonElement) =
        Tool(name, description, schema, false, run)

    private fun prop(type: String, description: String) = buildJsonObject { put("type", type); put("description", description) }

    private fun intArrayProp(description: String) = buildJsonObject {
        put("type", "array"); put("description", description); putJsonObject("items") { put("type", "integer") }
    }

    private fun stepsProp() = buildJsonObject {
        put("type", "array")
        put(
            "description",
            "Workout steps in order. Simple step: {\"kind\":\"warmup|run|recovery|cooldown|rest\", \"distanceM\":1000 OR \"timeSec\":300, " +
                "\"zone\":\"easy|marathon|half|threshold|tenK|fiveK|interval|rep\" (optional, default easy), \"note\":\"...\"}. " +
                "Repeat: {\"kind\":\"repeat\",\"times\":6,\"steps\":[simple steps]}. Usually: warmup, main part, cooldown.",
        )
        putJsonObject("items") { put("type", "object") }
    }

    private fun schema(vararg props: Pair<String, JsonObject>, required: List<String> = emptyList()) = buildJsonObject {
        put("type", "object")
        putJsonObject("properties") { for ((k, v) in props) put(k, v) }
        if (required.isNotEmpty()) putJsonArray("required") { required.forEach { add(JsonPrimitive(it)) } }
    }

    private companion object {
        const val MAX_NOTE = 1000
        val WEEKDAYS = listOf("monday", "tuesday", "wednesday", "thursday", "friday", "saturday", "sunday")
    }
}
