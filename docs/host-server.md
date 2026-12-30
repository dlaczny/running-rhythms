# Host server

The Host server is started manually in the app (**Start → Host server for AI**). It runs only while that screen is open: the screen stays awake, and leaving the screen or sending the app to the background stops the server. There is no background service.

## Connecting

The phone and the computer must be on the same Wi-Fi. The screen shows a ready-to-copy command with the address and token.

Claude Code:

```sh
claude mcp add --transport http running-rhythms http://192.168.1.24:8765/mcp --header "Authorization: Bearer rr_..."
```

Claude Desktop (via the `mcp-remote` bridge, needs Node.js), in `claude_desktop_config.json`:

```json
{
  "mcpServers": {
    "running-rhythms": {
      "command": "npx",
      "args": ["-y", "mcp-remote", "http://192.168.1.24:8765/mcp", "--allow-http", "--header", "Authorization:${RR_AUTH}"],
      "env": { "RR_AUTH": "Bearer rr_..." }
    }
  }
}
```

The server listens only on the phone's address on the private network (not on all interfaces), rejects clients outside private networks, and every request needs the token. Press "New" in the app to replace the token. Ports 8765-8774 are tried in order.

## What the AI can do

| Area | Level | Tools |
|---|---|---|
| Future workouts and weeks | edit, saved immediately | `update_workout`, `move_workout`, `list_workout_alternatives`, `apply_workout_alternative`, `swap_workouts`, `add_workout`, `remove_workout` |
| Workout notes | edit future days; past ones read only (the runner edits them in the app) | `set_workout_note` (empty text clears; the note stays on its day through regenerate; shown as `note` in `get_workouts` / `get_workout`) |
| Plan as PDF | read | `export_plan_pdf` (`from`, `to`; returns base64), or raw `GET /api/plan.pdf?from=&to=` |
| Comparison with Garmin, missed workouts | read, plus reschedule or skip a missed one | `compare_workout`, `get_missed_workouts`, `reschedule_missed_workout`, `refresh_runs` (fetches runs and laps from Garmin) |
| Weekly summary | read | `get_weekly_summary` (done, missed, planned vs actual km, deviations per Garmin, marathon forecast change) |
| Race forecast | read | `get_race_forecast` (time today and expected on race day against the goal, with a verdict: realistic, stretch, unrealistic; a marathon also gets a likely range) |
| First start (no plan yet) | creates the first plan | `get_onboarding` (works without a plan; `get_overview` answers the same), `create_plan` (`races` or `goal`, plus level, run days and an optional current result; only while there is no plan), `complete_onboarding` (ends the welcome screens) |
| Races, goals, regenerating the plan | changes the plan | `get_races` (`planOutdated` is also true when the app has newer training rules than the plan), `save_race`, `delete_race`, `regenerate_plan` (`manual_changes`: `keep` preserves hand-made swaps and moved workouts, `overwrite` replaces them; logged and undoable via `undo_change`) |
| Garmin calendar (the watch) | edit; signing in to Garmin is only the runner's | `get_watch_status` (each workout: `current`, `outdated`, `not_sent`), `send_to_watch` (`ids` or `days`), `remove_from_watch`, `set_watch_settings` (`auto_send`, `days`). Workouts on the watch that change or leave the plan are updated automatically |
| Paces after a race or time trial, and Pace Insights | edit | `get_pace_insights` (`raceOffer` when a result was clearly better than the plan expected), `accept_pace_offer`, `decline_pace_offer` (`source`: `speed`, `endurance` or `race`) |
| Backup | read; restoring changes only what lies ahead | `export_backup`, or raw `GET /api/backup`; `import_backup` (past and completed workouts and runs stay as they are) |
| Notifications | edit, saved immediately | `get_notification_settings`, `set_notification_settings` |
| Best hour for a run | edit, saved immediately; the calendar permission itself is only the runner's to give | `get_best_run_time` (today to two days ahead), `get_best_time_settings`, `set_best_time_settings` (`place` is a town name; when several match, the answer lists them for `place_index`). Calendar events are used as busy or free only; titles are never read |
| Shoes | not part of the plan | `get_shoes` (mileage, notes, recommendations, replacement forecast from the plan and the recommendations, runs without a shoe), `save_shoe`, `delete_shoe`, `set_shoe_recommendation` (which runs suit the shoe, with a reason; shown on those workouts and returned by `get_workout`/`get_workouts` as `recommendedShoes`), `set_run_shoe` (adds a run's distance to the shoe). The app applies no rules of its own: the AI decides and the app only stores and shows. Logged and undoable with `undo_change`; the runner can also add and edit shoes by hand in the app, but the recommendations are only set by the AI |
| Garmin data (predictions, VO2max, records, heart rate) | read | `get_athlete` |
| How the app works | read | `get_app_guide` |
| Training settings: days, level, current form, time off | edit | `update_settings` (re-plans from today immediately) |
| Strength and mobility | edit future sessions; the settings refill them immediately | `get_support_sessions`, `list_exercises` (by kind and equipment), `update_support_settings` (on/off, the equipment the runner has, and whether it is one weight or a pair), `save_support_session`, `delete_support_session`, `complete_support_session`. Logged and undoable with `undo_change` |
| Completed runs and history | read only | `get_overview`, `get_workouts`, `get_workout`, `get_activities`, `list_changes` |
| Which hill to look for | worked out from the steps and paces, so it changes with them | `hill` in `get_workout` and `list_alternatives`, for workouts with uphill reps |

The boundary is enforced by code (`host/Policy.kt`), not by tool descriptions: a past or completed workout cannot be changed, a race workout changes only through the race list (`save_race` then `regenerate_plan`), and every change needs a short `reason`.

## Change log and undo

Every AI change, and every change the runner makes that rebuilds or moves workouts, is stored in the change log together with the plan before the change (the last 100). The app shows the changes of the current session (and a summary after the server stops) with an "Undo" button. Undoing restores the plan from before that change, so it also removes later changes. The AI can undo the same way (`undo_change` with any id), including changes to the race list. `list_changes` shows old → new differences for each entry.

## REST

The same tools are available over REST: `GET /api/tools` and `POST /api/tools/{name}` with a JSON body, for example:

```sh
curl -H "Authorization: Bearer $TOKEN" -d '{}' http://PHONE_IP:8765/api/tools/get_overview
```

Refusals are HTTP 422 with an explanation.

## Module

`host/` is plain JVM without Room, so it is tested without a device: `Tools.kt` (operations and rules), `Mcp.kt` (JSON-RPC), `HostServer.kt` (Ktor CIO), `Policy.kt`, `Network.kt`. The app plugs the database in through `PlanAccess` (`app/.../hostmode/HostController.kt`). Server messages are English only; generated plan texts follow the language of the app.

## Open items

- AI proposals live in memory until the end of the session; approving them is manual.
- Testing on a real phone: the Ktor CIO server passes the JVM tests and builds into the APK, but is still being exercised on devices.
