# Running Rhythms

**Open-source Runna alternative: a free, private running-plan app for Android with Garmin sync and AI control (MCP).**

A personal running-plan app for Android: race-based training plans, paces that follow your fitness, Garmin sync, and a built-in **Host server** that lets an AI agent (Claude Desktop, Claude Code, any MCP client) read your training and edit your *future* plan.

No accounts, no subscription, no cloud. Everything lives on your phone. The app is installed from GitHub releases, not Google Play.

## Features

- **Plan generator**: pick your races (5K to marathon, priorities, goal times), training days, level and current fitness; the app builds a periodised plan (base, build, peak, taper, recovery) with intervals, tempo, hills, long runs and deload weeks. Hard sessions are sized from your weekly distance, so about three quarters or more of your running stays easy, and the long run grows by at most 10 % at a time.
- **Two pace states**: speed (from 5K/10K) and endurance (from half/marathon) drive the pace of each session type.
- **Calendar and Home**: weekly progress, race countdown, move or swap workouts, pick alternatives for a session, shorten a long run.
- **Strength and mobility**: two short sessions a week placed around your running, filled from the equipment you have (bands, dumbbells, kettlebell, step, roller, or nothing), with an offline animation for every exercise.
- **Garmin**: read your runs and laps from your phone (automatically when you open the app, at most once an hour, and before the weekly plan check), compare a finished run with its workout step by step, send workouts to your watch through Garmin Connect (tokens stored encrypted with the Android Keystore). When the plan changes, workouts already on the watch are updated or removed; optionally the coming days are sent by themselves. A clearly better race or time trial result comes with an offer of new paces.
- **Missed workouts**: get a suggestion to reschedule or drop them.
- **Notifications**: today's workout, a summary when a run is done, a missed workout with buttons to move or skip it, races, the weekly plan check, shoes with less than 100 km left (the distance is yours to change), an expired Garmin sign-in and (off by default) tomorrow's workout. Each has its own switch.
- **Title for Strava**: a finished workout has a button, in the app and in its notification, that copies the workout title and opens Strava, where you paste it. No Strava account is connected.
- **Best hour for a run**: the workout notification suggests when to go out, from the hourly weather, daylight and (if you allow it) busy times in your phone's calendar: light and dry hours in winter, cooler hours around sunset in the heat. You type in your town once; the app does not use GPS.
- **Widgets**: next workouts, today's workout, race countdown.
- **Backup**: Android Auto Backup of your plan and history (Garmin and Host server tokens are excluded), plus a JSON file you can save wherever you like and restore from (Settings → Backup). After restoring on a new phone the app asks you to sign in to Garmin again; the same message appears when Garmin stops accepting the saved sign-in (about once a year). See [docs/backup-restore-test.md](docs/backup-restore-test.md).
- **Host server**: API and MCP server on your home network so an AI can use every feature of the app (see below).
- **Languages**: English and Polish. The app follows the phone language and uses English for any other language.

## Install

1. Download the latest `.apk` from the [Releases](../../releases) page on your Android phone (Android 8.0 / API 26 or newer).
2. Open it and allow installing from your browser or file manager when Android asks.
3. The app looks for a newer release on GitHub at most once a day (an anonymous request; nothing about you or your plan is sent, and no GitHub token is stored). When there is one, Settings → Updates opens the APK download and Android asks for one confirmation to install it. While the repository is private, GitHub shows no releases to an anonymous caller, so the app says it cannot see any; download updates from the Releases page by hand until the repository is public.

## Build from source

Requirements: JDK 17 or newer (JBR from Android Studio works) and the Android SDK (platform 37.2). Create `local.properties` with `sdk.dir=...` if your IDE has not.

```powershell
$env:JAVA_HOME="C:\Program Files\Android\Android Studio\jbr"; .\gradlew.bat test assembleDebug
```

```sh
./gradlew test assembleDebug
```

The debug APK is written to `app/build/outputs/apk/debug/app-debug.apk`. CI (`.github/workflows/ci.yml`) runs the same command on every push to `master` and on every pull request.

## Releases

Pushing a tag that matches `versionName` in `app/build.gradle.kts` publishes an APK to GitHub Releases:

```sh
git tag v0.7.5 && git push origin v0.7.5
```

The `Release` workflow (`.github/workflows/release.yml`) runs the tests, builds the APK and creates the release with generated notes.

**Signing.** Android only updates an app in place when every version is signed with the same key. Until a release key is configured, the workflow publishes a debug-signed APK (`running-rhythms-vX.Y.Z-debug.apk`). To publish properly signed releases:

1. Generate a keystore once and keep it safe (losing it means users must reinstall): `keytool -genkeypair -v -keystore release.jks -alias rr -keyalg RSA -keysize 4096 -validity 10000`
2. Add these repository secrets (Settings → Secrets and variables → Actions): `RR_KEYSTORE_BASE64` (`base64 -w0 release.jks`), `RR_KEYSTORE_PASSWORD`, `RR_KEY_ALIAS`, `RR_KEY_PASSWORD`.

The keystore is never committed (`*.jks` is git-ignored). Keep in mind that APKs signed with the debug key and with the release key cannot update each other.

## Host server: let an AI use the app

In the app open **Start → Host server for AI**. The server runs only while that screen is open (the screen stays awake), listens only on the phone's address on your private Wi-Fi, and requires a secret token that you can regenerate at any time. The screen shows the address (for example `192.168.1.24:8765`) and the token.

The AI can read everything (plan, workouts, runs, laps, races, Garmin data, change log, an app guide) and can change **only the future**: workouts, races, goals, settings, availability. Past and completed workouts are read-only; the rule is enforced in code. Every change that affects the plan, the AI's with a reason, is in the change history and can be undone from the app (Settings → Change history) or by the AI itself.

> **Security.** The server speaks plain HTTP, so the token travels unencrypted. Use it only on a network you trust (your home Wi-Fi), never on public, hotel, work or guest Wi-Fi. Anyone on the same network who knows the token can read and change your future plan, so treat it like a password: do not share it or paste it into chats, and press **New** to replace it if it leaked. The token is not included in backups.

### Claude Code

```sh
claude mcp add --transport http running-rhythms http://192.168.1.24:8765/mcp --header "Authorization: Bearer YOUR_TOKEN"
```

### Claude Desktop

Claude Desktop talks to local HTTP MCP servers through the `mcp-remote` bridge (needs Node.js). Add this to `claude_desktop_config.json` (Settings → Developer → Edit Config), using the address and token shown in the app, then restart Claude Desktop:

```json
{
  "mcpServers": {
    "running-rhythms": {
      "command": "npx",
      "args": [
        "-y",
        "mcp-remote",
        "http://192.168.1.24:8765/mcp",
        "--allow-http",
        "--header",
        "Authorization:${RR_AUTH}"
      ],
      "env": {
        "RR_AUTH": "Bearer YOUR_TOKEN"
      }
    }
  }
}
```

The phone and the computer must be on the same Wi-Fi, and the phone address can change, so update it when it does.

### Things to ask

- "Give me an overview of my training: what did I run this week and what is coming up?"
- "Compare yesterday's run with the planned workout. Was I too fast on the intervals?"
- "I missed Tuesday's workout. Where can I fit it in without two hard days in a row?"
- "I'm travelling from 3 to 10 March. Add time off and adjust the plan."
- "Make my long run on Sundays and use 4 running days per week, then regenerate the plan."
- "Add a 10K race on 14 March as a B race and show me what changed. Undo it if the plan gets worse."
- "Swap Thursday's tempo for an easier alternative."
- "Summarise my last four weeks and what to focus on."

Full tool list, REST usage and rules: [docs/host-server.md](docs/host-server.md).

## Project layout

| Module | Contents |
|---|---|
| `domain` | Pure Kotlin: model, plan generator, paces, pace analysis, comparison |
| `data` | Room database, backup format |
| `garmin` | Garmin Personal API and Garmin Connect client |
| `host` | Ktor HTTP server with REST and MCP tools and the rules for AI |
| `app` | Jetpack Compose UI, widgets, wiring |

More in [docs/architecture.md](docs/architecture.md) and [docs/roadmap.md](docs/roadmap.md).

## License and trademark

The source code is licensed under the [GNU General Public License v3.0](LICENSE). You may use, study, change and share it, and anyone who distributes a modified version must make its source available under the same license.

The name "Running Rhythms" and the RR logo are not covered by that license. They identify this project, and I reserve them. If you publish a fork or a modified build, give it a different name and a different logo, and do not suggest that it is the original app or endorsed by it. The same approach is used by projects such as Nextcloud.

## Weather data

Forecasts and the town search come from [Open-Meteo](https://open-meteo.com/) (data licensed under [CC BY 4.0](https://creativecommons.org/licenses/by/4.0/)), with no account or key. The app sends only the town name you search for and coordinates rounded to about 1 km. Calendar events stay on the phone: the app reads when you are busy, never the titles.

## Disclaimer

Running Rhythms is an independent hobby project. It is not affiliated with or endorsed by Garmin or Runna ("Runna" is a trademark of its owner and is named here only to describe what this project is an alternative to), and training plans are not medical advice.

**Garmin connection.** Garmin has no public API for personal use of the Connect app, so sign-in and workout upload use the same unofficial, undocumented interface as the Garmin Connect mobile app. It can change or stop working at any time, and using it may not comply with Garmin's terms of service. The sign-in uses a public application key fetched at runtime from a third-party host (the [garth](https://github.com/matin/garth) project). Use this feature at your own risk. Your Garmin password is sent only to Garmin and is not stored; only the resulting tokens are kept, encrypted with the Android Keystore and excluded from backups.
