# Testing backup and restore

Auto Backup saves only the Room database (plan, races, history, settings). The Garmin sign-in and the Host server token stay on the phone on purpose (`res/xml/backup_rules.xml`, `data_extraction_rules.xml`).

What a restored phone should do: open with the plan, races and history intact, show a **Garmin sign-in needed** card on Today (and in Settings → Garmin Connect) because the sign-in was not restored, and work normally after signing in again. A phone that never connected Garmin, or where Garmin was disconnected on purpose, shows no such card.

## Steps with a computer and adb

1. Install the app, create a plan, sign in to Garmin and sync once.
2. `adb shell bmgr enable true`, then `adb shell bmgr backupnow com.dlaczny.runningrhythms`.
3. `adb uninstall com.dlaczny.runningrhythms`, then install the same APK again. Android restores the backup on install.
4. Open the app. Check the plan, races and history, and the Garmin card described above.

Android only restores a backup into the same or a newer app version, so a restore never loads a newer database into an older app.

Without a computer: Settings → System → Backup shows the last backup; setting up a new phone with "restore from old phone" runs the same restore.

## Backup file

1. Settings → Backup → **Save backup to a file**, pick a folder.
2. Change the plan (for example move a workout), then **Restore from a file** and pick that file. The dialog shows its date and contents.
3. Check that the plan, races, shoes and settings are as they were, and that Settings → Change history has a "Backup restored" entry whose **Undo** brings back the changed plan.
4. Pick some other file: the app says it is not a backup and changes nothing.
