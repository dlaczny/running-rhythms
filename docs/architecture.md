# Architecture

Running Rhythms is a native Android app (Kotlin, Jetpack Compose) for personal running plans. There are no accounts, subscriptions or cloud services: everything runs on the phone, which is the only source of truth.

```
 Phone
 ├── domain/   pure Kotlin: model, plan generator, paces, pace state, matching, comparison (JUnit tests)
 ├── data/     Room (SQLite): plan, weeks, workouts, activities, laps, pace state, change log; backup format
 ├── garmin/   Garmin Personal API (read runs) + Garmin Connect (sign-in, send workouts)
 ├── host/     embedded HTTP server (Ktor): REST + MCP for AI agents, on demand only
 └── app/      Compose screens, widgets, backup, over-the-air updates
            ▲
            │  home Wi-Fi, http://<phone IP>:<port>
     AI agent on a PC (MCP client, e.g. Claude Desktop or Claude Code)
```

## Modules

| Module | Contents |
|---|---|
| `domain` | Pure Kotlin, no Android dependencies. Model, plan generator, paces (speed and endurance), pace analysis, run-to-workout matching, workout alternatives, plan diff. |
| `data` | Room database, repository, JSON backup/restore. |
| `garmin` | Garmin sign-in (SSO widget flow with MFA), Personal API client, workout conversion to Garmin's format. Tokens are stored encrypted with the Android Keystore. |
| `host` | Pure JVM server code (no Room): `Tools.kt` (operations and rules), `Mcp.kt` (JSON-RPC), `HostServer.kt` (Ktor CIO), `Policy.kt`, `Network.kt`. See [host-server.md](host-server.md). |
| `app` | Compose UI, widgets, backup, app wiring (`hostmode/HostController.kt` connects the database to the host module). |

## Language

User-facing text exists in English (default) and Polish. The app follows the phone language and falls back to English for anything else. Android resources (`values/`, `values-pl/`) cover the UI; the pure-JVM `domain` module carries its own catalogs for generated texts (workout titles, notes, guide, comparisons) selected by `Lang`. Host server (API/MCP) messages are English only.

## Design rules

- **Everything on the phone.** Local database, Garmin straight from the phone, backups through Android and as a file you choose.
- **Everything an AI can do, the app can do, and the other way around.** Every feature is readable and controllable through the host server (MCP/REST), not only through the UI.
- **AI writes only to the future.** Past and completed workouts are read-only for AI. The boundary is enforced in code (`host/Policy.kt`), not just in tool descriptions. Every AI change is logged with the plan before the change and can be undone.
- **Host server on demand.** Started manually, runs only while its screen is open, listens only on the phone's private network address and requires a secret token.

## Backup

Android Auto Backup saves the database (limit 25 MB). To stay far below it, the change log keeps the last 100 entries, each with a compressed copy of the plan before the change.

The runner can also save everything as one JSON file with a format version (`data/BackupFormat.kt`), written through the system file picker (Storage Access Framework) to any folder, for example on Google Drive, and restore it. No Google Cloud project or OAuth keys are needed. The file has the plan, races, runs, shoes and settings; Garmin tokens, the Host server token and the change log are never part of it. A restore is logged, so the plan before it can be brought back.

## Updates

The app is distributed as an APK from GitHub releases rather than Google Play. It checks for new releases and opens the release page for the download; Android installs an update only when it has the same signature.

## Garmin calendar

`domain/Watch.kt` decides what the Garmin calendar needs: each sent workout keeps a key of its title and steps, so a move or an edit marks the copy as outdated, and workouts that leave the plan are queued for deletion. `app/GarminCalendar.kt` does the sending, one update at a time, after every plan change (through WorkManager, so it waits for a connection). Workouts never sent before go out only when the runner or the AI asks, or when automatic sending is on (off by default).

## Garmin notes

Mobile SSO sign-in is blocked (401/429) for third-party clients, so sign-in uses Garmin's SSO embed widget with MFA. OAuth2 tokens last about 27 hours; refresh and rate-limit (429) handling are part of the client.
