package com.dlaczny.runningrhythms.widget

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.dlaczny.runningrhythms.data.Repository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.launch
import androidx.glance.appwidget.updateAll

suspend fun updateAllWidgets(context: Context) {
    UpcomingWidget().updateAll(context)
    TodayWidget().updateAll(context)
    CountdownWidget().updateAll(context)
}

/**
 * Keeps the widgets in step with the data: any change to the plan, the runs or the race list,
 * from the app or from the AI through the host server, redraws them.
 */
object WidgetUpdater {
    private var started = false

    @OptIn(FlowPreview::class)
    fun start(context: Context, repo: Repository) {
        if (started) return
        started = true
        val app = context.applicationContext
        if (android.os.Build.VERSION.SDK_INT >= 35) CoroutineScope(Dispatchers.Default).launch {
            runCatching {
                val m = androidx.glance.appwidget.GlanceAppWidgetManager(app)
                m.setWidgetPreviews(UpcomingWidgetReceiver::class)
                m.setWidgetPreviews(TodayWidgetReceiver::class)
                m.setWidgetPreviews(CountdownWidgetReceiver::class)
            }
        }
        CoroutineScope(SupervisorJob() + Dispatchers.Default).launch {
            combine(repo.observePlan(), repo.observeActivities(), repo.racesFlow) { _, _, _ -> }
                .debounce(500)
                .collect { runCatching { updateAllWidgets(app) } }
        }
    }
}

/** A new day (or a changed clock) changes "today" without any data changing. */
class WidgetTimeReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val pending = goAsync()
        CoroutineScope(Dispatchers.Default).launch {
            try { updateAllWidgets(context.applicationContext) } finally { pending.finish() }
        }
    }
}
