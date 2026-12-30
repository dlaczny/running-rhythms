package com.dlaczny.runningrhythms

import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.widget.Toast

/**
 * Strava gives a run synced from Garmin a title of its own. This copies the workout's title and opens
 * Strava, where the runner pastes it. Nothing is sent anywhere and no Strava account is connected.
 */
object StravaTitle {
    private const val PACKAGE = "com.strava"

    private fun launcher(context: Context): Intent? = context.packageManager.getLaunchIntentForPackage(PACKAGE)

    fun installed(context: Context): Boolean = launcher(context) != null

    fun copyAndOpen(context: Context, title: String) {
        context.getSystemService(ClipboardManager::class.java)?.setPrimaryClip(ClipData.newPlainText(title, title))
        // Android 13+ shows what was copied by itself.
        if (Build.VERSION.SDK_INT < 33) Toast.makeText(context, Txt.s(R.string.strava_copied), Toast.LENGTH_SHORT).show()
        launcher(context)?.let { context.startActivity(it.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
    }

    /** What the button in the workout-done notification opens; [tag] and [notificationId] name the notification to close. */
    fun intent(context: Context, title: String, tag: String, notificationId: Int): Intent =
        Intent(context, StravaTitleActivity::class.java)
            // The data keeps the buttons of different workouts apart; extras alone would not.
            .setData(Uri.fromParts("rr", "strava/$tag", null))
            .putExtra(StravaTitleActivity.TITLE, title).putExtra(StravaTitleActivity.TAG, tag).putExtra(StravaTitleActivity.ID, notificationId)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
}

/** Has no screen. Android lets a notification button open another app only through an activity, not a receiver. */
class StravaTitleActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        intent.getStringExtra(TITLE)?.let { StravaTitle.copyAndOpen(this, it) }
        getSystemService(android.app.NotificationManager::class.java)?.cancel(intent.getStringExtra(TAG), intent.getIntExtra(ID, 0))
        finish()
    }

    companion object {
        const val TITLE = "title"
        const val TAG = "tag"
        const val ID = "id"
    }
}
