package com.dlaczny.runningrhythms

import androidx.compose.ui.res.stringResource

import android.Manifest
import android.content.Context
import android.content.Intent
import android.graphics.Color as AColor
import android.os.Build
import android.os.Bundle
import androidx.annotation.StringRes
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.TextButton
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import com.dlaczny.runningrhythms.hostmode.HostServerScreen
import com.dlaczny.runningrhythms.notify.Reminders
import com.dlaczny.runningrhythms.ui.AppModel
import com.dlaczny.runningrhythms.ui.C
import com.dlaczny.runningrhythms.ui.CalendarScreen
import com.dlaczny.runningrhythms.ui.GarminScreen
import com.dlaczny.runningrhythms.ui.OnboardingScreen
import com.dlaczny.runningrhythms.ui.HomeScreen
import com.dlaczny.runningrhythms.ui.PlanScreen
import com.dlaczny.runningrhythms.ui.ProgressScreen
import com.dlaczny.runningrhythms.ui.RrTheme
import com.dlaczny.runningrhythms.ui.SettingsScreen
import com.dlaczny.runningrhythms.ui.WizardScreen
import com.dlaczny.runningrhythms.ui.WeeklySummaryScreen
import com.dlaczny.runningrhythms.ui.HrZonesScreen
import com.dlaczny.runningrhythms.ui.GuideScreen
import com.dlaczny.runningrhythms.ui.RacesScreen
import com.dlaczny.runningrhythms.ui.WorkoutScreen
import kotlinx.coroutines.flow.MutableStateFlow

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(statusBarStyle = SystemBarStyle.dark(AColor.TRANSPARENT), navigationBarStyle = SystemBarStyle.dark(AColor.TRANSPARENT))
        val app = application as RrApp
        // Not when Android brings the app back from recents with the old intent.
        if (savedInstanceState == null && intent?.flags?.and(Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY) == 0) openRequest.value = intent?.getStringExtra(EXTRA_OPEN)
        setContent { RrTheme { App(app, openRequest) } }
    }

    /** What a tapped notification asks to show; null once shown. */
    private val openRequest = MutableStateFlow<String?>(null)

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        intent.getStringExtra(EXTRA_OPEN)?.let { openRequest.value = it }
    }

    override fun onStart() {
        super.onStart()
        (application as RrApp).inFront = true
    }

    /** The host server runs only while the app is in front. */
    override fun onStop() {
        super.onStop()
        (application as RrApp).inFront = false
        if (!isChangingConfigurations) (application as RrApp).host.stop()
    }

    companion object {
        /** Intent extra: [OPEN_WORKOUT] plus a workout id, or one of the other OPEN_ values. */
        const val EXTRA_OPEN = "open"
        const val OPEN_WORKOUT = "workout:"
        const val OPEN_GARMIN = "garmin"
        const val OPEN_RACES = "races"
        const val OPEN_PROGRESS = "progress"
        const val OPEN_SHOES = "shoes"
    }
}

private enum class Tab(@StringRes val label: Int) { TODAY(R.string.tab_today), CALENDAR(R.string.tab_calendar), PLAN(R.string.tab_plan), RACES(R.string.tab_races), PROGRESS(R.string.tab_progress) }

/** Screens that open over the tabs. */
private enum class Over { SETTINGS, GARMIN, HOST, HR, GUIDE, WEEKLY, REMINDERS, SHOES, SUPPORT, EXERCISES, BEST_TIME, BACKUP, CHANGES }

@Composable
private fun App(app: RrApp, openRequest: MutableStateFlow<String?>) {
    val scope = rememberCoroutineScope()
    val model = remember { AppModel(app.repository, app.garminClient, app.garmin, app.activitySync, app.garminCalendar, runCatching { app.packageManager.getPackageInfo(app.packageName, 0).versionName }.getOrNull().orEmpty(), scope) }
    val plan by model.plan.collectAsState()
    val loaded by model.loaded.collectAsState()
    val activities by model.activities.collectAsState()
    val garmin by model.garminState.collectAsState()
    val busy by model.busy.collectAsState()
    val message by model.message.collectAsState()
    val lastSync by model.lastSync.collectAsState()
    val outdated by model.planOutdated.collectAsState()
    val newRules by model.newRules.collectAsState()
    val manual by model.manualChanges.collectAsState()
    var askManual by rememberSaveable { mutableStateOf(false) }
    val welcomeDone by model.welcomeDone.collectAsState()
    // Kept here, not in the welcome screen, so coming back from the AI server screen lands on the same page.
    var welcomePage by rememberSaveable { mutableStateOf(0) }
    val races by model.races.collectAsState()
    val athlete by model.athlete.collectAsState()
    val snackbar = remember { SnackbarHostState() }
    // Once a day at most, quietly: is there a newer release on GitHub?
    LaunchedEffect(Unit) {
        val v = runCatching { app.packageManager.getPackageInfo(app.packageName, 0).versionName }.getOrNull()
        if (v != null) model.checkForUpdate(v)
    }

    // Every time the app comes to the front (at most once an hour): fetch new runs, so finished workouts get ticked off.
    LifecycleEventEffect(Lifecycle.Event.ON_START) { model.autoSync() }

    var tab by rememberSaveable { mutableStateOf(Tab.TODAY) }
    var openWorkoutId by rememberSaveable { mutableStateOf<String?>(null) }
    var openSupportId by rememberSaveable { mutableStateOf<String?>(null) }
    // null: closed; "new": a fresh plan; "edit": starting from the current plan's answers.
    var wizard by rememberSaveable { mutableStateOf<String?>(null) }
    // A stack of screens over the tabs, such as settings → Garmin.
    var over by rememberSaveable { mutableStateOf(listOf<Over>()) }
    var calendarWeek by rememberSaveable { mutableStateOf<String?>(null) }
    // Keeps a tab as it was left (calendar week, scroll position) while a workout or another screen covers it.
    // Switching tabs starts a new visit, so the tab opens fresh.
    val tabStates = rememberSaveableStateHolder()
    var tabVisit by rememberSaveable { mutableStateOf(0) }
    val goTo: (Tab, String?) -> Unit = { t, week ->
        tabStates.removeState(tabVisit)
        tabVisit++
        tab = t
        calendarWeek = week
    }

    val request by openRequest.collectAsState()
    LaunchedEffect(request, loaded) {
        val r = request ?: return@LaunchedEffect
        if (!loaded) return@LaunchedEffect
        openRequest.value = null
        wizard = null
        openWorkoutId = null
        openSupportId = null
        over = emptyList()
        when {
            r.startsWith(MainActivity.OPEN_WORKOUT) -> openWorkoutId = r.removePrefix(MainActivity.OPEN_WORKOUT)
            r == MainActivity.OPEN_GARMIN -> over = listOf(Over.GARMIN)
            r == MainActivity.OPEN_RACES -> goTo(Tab.RACES, null)
            r == MainActivity.OPEN_SHOES -> over = listOf(Over.SHOES)
            r == MainActivity.OPEN_PROGRESS -> goTo(Tab.PROGRESS, null)
        }
    }
    AskForNotifications(ready = loaded && plan != null, model)

    LaunchedEffect(message) {
        message?.let {
            snackbar.showSnackbar(it)
            model.clearMessage()
        }
    }
    val back: () -> Unit = {
        when {
            wizard != null -> wizard = null
            openWorkoutId != null -> openWorkoutId = null
            openSupportId != null -> openSupportId = null
            over.isNotEmpty() -> over = over.dropLast(1)
            else -> goTo(Tab.TODAY, null)
        }
    }
    BackHandler(enabled = openWorkoutId != null || openSupportId != null || wizard != null || over.isNotEmpty() || tab != Tab.TODAY, onBack = back)

    if (askManual) AlertDialog(
        onDismissRequest = { askManual = false },
        containerColor = C.Card2,
        title = { Text(stringResource(R.string.main_manual_title), color = C.Text) },
        text = { Text(stringResource(R.string.main_manual_body, manual.size), color = C.Text) },
        confirmButton = { TextButton(onClick = { askManual = false; model.regenerate(true) }) { Text(stringResource(R.string.main_keep), color = C.Lime) } },
        dismissButton = {
            Row {
                TextButton(onClick = { askManual = false }) { Text(stringResource(R.string.common_cancel), color = C.Muted) }
                TextButton(onClick = { askManual = false; model.regenerate(false) }) { Text(stringResource(R.string.main_overwrite), color = C.Muted) }
            }
        },
    )

    // A first start with no plan: welcome screens before anything else (the AI creating a plan ends them too).
    val welcome = loaded && plan == null && !welcomeDone && wizard == null && over.isEmpty()
    val showTabs = wizard == null && openWorkoutId == null && openSupportId == null && over.isEmpty()
    Scaffold(
        containerColor = C.Bg,
        snackbarHost = { SnackbarHost(snackbar) },
        bottomBar = {
            if (showTabs && plan != null) Column {
                val regenerate = { if (manual.isEmpty()) model.regenerate() else askManual = true }
                if (outdated) OutdatedBar(R.string.main_races_changed, R.string.main_plan_outdated, busy, onRegenerate = regenerate)
                else if (newRules) OutdatedBar(R.string.main_new_rules, R.string.main_new_rules_text, busy, onKeep = model::keepOldRules, onRegenerate = regenerate)
                TabBar(tab) { goTo(it, null) }
            }
        },
    ) { padding ->
        Column(Modifier.fillMaxSize().background(C.Bg).padding(bottom = padding.calculateBottomPadding()).statusBarsPadding()) {
            if (busy != null) LinearProgressIndicator(Modifier.fillMaxWidth().height(2.dp), color = C.Lime, trackColor = C.Bg)
            if (!loaded) {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator(color = C.Lime) }
                return@Column
            }
            val open = openWorkoutId?.let { id -> plan?.workouts?.firstOrNull { it.id == id } }
            val session = openSupportId?.let { id -> plan?.supportSessions?.firstOrNull { it.id == id } }
            // A replan may have replaced the open session.
            LaunchedEffect(openSupportId, session == null) { if (session == null) openSupportId = null }
            val top = over.lastOrNull()
            Box(Modifier.weight(1f).then(if (!showTabs || plan == null) Modifier.navigationBarsPadding() else Modifier)) {
                when {
                    welcome -> OnboardingScreen(
                        garmin, model, busy, welcomePage, { welcomePage = it },
                        onStart = { model.finishWelcome(); wizard = "first" }, onSkip = { model.finishWelcome() }, onAi = { over = over + Over.HOST },
                    )
                    wizard != null -> WizardScreen(
                        model,
                        skipConnect = wizard == "first",
                        initial = if (wizard == "edit") plan?.profile else null,
                        races = races,
                        garmin = garmin,
                        busy = busy,
                        onDone = { wizard = null; goTo(Tab.TODAY, null) },
                        onCancel = { wizard = null },
                    )
                    open != null -> WorkoutScreen(open, remember(open, activities) { open.run(activities.associateBy { it.id }) }, garmin, model, busy, back)
                    session != null -> com.dlaczny.runningrhythms.ui.SupportSessionScreen(session, plan!!, model, busy, back)
                    top == Over.SUPPORT -> com.dlaczny.runningrhythms.ui.SupportSettingsScreen(plan, model, onLibrary = { over = over + Over.EXERCISES }, onBack = back)
                    top == Over.EXERCISES -> com.dlaczny.runningrhythms.ui.ExerciseLibraryScreen(plan, back)
                    top == Over.WEEKLY -> WeeklySummaryScreen(plan, activities, onOpen = { openWorkoutId = it.id }, onBack = back)
                    top == Over.SHOES -> com.dlaczny.runningrhythms.ui.ShoesScreen(model, back)
                    top == Over.GUIDE -> GuideScreen(back)
                    top == Over.REMINDERS -> com.dlaczny.runningrhythms.ui.RemindersScreen(model, back, onBestTime = { over = over + Over.BEST_TIME })
                    top == Over.BEST_TIME -> com.dlaczny.runningrhythms.ui.BestTimeScreen(plan, model, app.bestTimes, back)
                    top == Over.BACKUP -> com.dlaczny.runningrhythms.ui.BackupScreen(model, busy, back)
                    top == Over.CHANGES -> com.dlaczny.runningrhythms.ui.ChangesScreen(model, busy, back)
                    top == Over.HOST -> HostServerScreen(app.host, back)
                    top == Over.HR -> HrZonesScreen(athlete, garmin.signedIn, model, busy, back)
                    top == Over.GARMIN -> GarminScreen(garmin, activities, lastSync, model, busy, back)
                    top == Over.SETTINGS -> SettingsScreen(
                        plan, garmin, lastSync, model, busy, back,
                        onGarmin = { over = over + Over.GARMIN }, onHost = { over = over + Over.HOST }, onReminders = { over = over + Over.REMINDERS }, onEditPlan = { wizard = "edit" }, onHrZones = { over = over + Over.HR }, onGuide = { over = over + Over.GUIDE }, onShoes = { over = over + Over.SHOES }, onSupport = { over = over + Over.SUPPORT }, onBestTime = { over = over + Over.BEST_TIME }, onBackup = { over = over + Over.BACKUP }, onChanges = { over = over + Over.CHANGES },
                    )
                    else -> tabStates.SaveableStateProvider(tabVisit) {
                        when (tab) {
                            Tab.TODAY -> HomeScreen(
                                plan, activities, garmin, busy, model,
                                onNewPlan = { wizard = "new" }, onOpen = { openWorkoutId = it.id },
                                onSettings = { over = listOf(Over.SETTINGS) }, onGarmin = { over = listOf(Over.GARMIN) }, onRaces = { goTo(Tab.RACES, null) }, onGuide = { over = listOf(Over.GUIDE) }, onCalendar = { goTo(Tab.CALENDAR, null) }, onSupport = { openSupportId = it.id },
                            )
                            Tab.CALENDAR -> CalendarScreen(plan, model, busy, calendarWeek, onOpen = { openWorkoutId = it.id }, onNewPlan = { wizard = "new" }, onSupport = { openSupportId = it.id })
                            Tab.RACES -> RacesScreen(plan, races, activities, athlete, model, busy)
                            Tab.PLAN -> PlanScreen(plan, model, onWeek = { goTo(Tab.CALENDAR, it) }, onEdit = { wizard = "edit" }, onNew = { wizard = "new" }, onIllness = { model.reportIllness(it) }, onEndIllness = { model.endIllness(it) }, onTimeOff = { i, r -> model.changeTimeOff(i, r) })
                            Tab.PROGRESS -> ProgressScreen(raceOffer = { com.dlaczny.runningrhythms.ui.RaceOfferCard(model, busy) }, plan = plan, activities = activities, athlete = model.athlete.collectAsState().value, onOpen = { openWorkoutId = it.id }, onWeekly = { over = listOf(Over.WEEKLY) }, onReplanFromActual = { model.regenerateFromActual(it) }, insights = model.insights.collectAsState().value, onAcceptPace = { model.acceptPaceOffer(it) }, onDeclinePace = { o, r -> model.declinePaceOffer(o, r) })
                        }
                    }
                }
            }
        }
    }
}

/** Android 13+ shows notifications only after the runner agrees: asked once, when there is a plan to remind about. */
@Composable
private fun AskForNotifications(ready: Boolean, model: AppModel) {
    val context = LocalContext.current
    val settings by model.notifications.collectAsState()
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {}
    LaunchedEffect(ready) {
        if (!ready || Build.VERSION.SDK_INT < 33 || !settings.anyEnabled || Reminders.allowed(context)) return@LaunchedEffect
        val prefs = context.getSharedPreferences("notifications", Context.MODE_PRIVATE)
        if (prefs.getBoolean("asked", false)) return@LaunchedEffect
        prefs.edit().putBoolean("asked", true).apply()
        ask.launch(Manifest.permission.POST_NOTIFICATIONS)
    }
}

/** The bottom bar from the mockups: five labels with a lime bar over the current one. */
@Composable
private fun TabBar(current: Tab, onSelect: (Tab) -> Unit) {
    Column(Modifier.fillMaxWidth().background(Color(0xFF111417))) {
        Box(Modifier.fillMaxWidth().height(1.dp).background(C.Line))
        Row(Modifier.fillMaxWidth().navigationBarsPadding().padding(horizontal = 12.dp, vertical = 6.dp)) {
            Tab.entries.forEach { t ->
                val on = t == current
                Column(
                    Modifier.weight(1f).height(52.dp).clip(RoundedCornerShape(12.dp)).clickable(role = Role.Tab) { onSelect(t) },
                    horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterVertically),
                ) {
                    Box(Modifier.width(28.dp).height(4.dp).clip(RoundedCornerShape(2.dp)).background(if (on) C.Lime else Color.Transparent))
                    Text(stringResource(t.label), fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = if (on) C.Lime else C.Muted)
                }
            }
        }
    }
}

/**
 * Shown over the tabs while the race list and the plan disagree: the plan has to be rebuilt before
 * it can be trusted again, so this stays until it is. Also offers a rebuild when the app has newer
 * training rules; that one can be declined with [onKeep].
 */
@Composable
private fun OutdatedBar(@StringRes title: Int, @StringRes text: Int, busy: String?, onKeep: (() -> Unit)? = null, onRegenerate: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().background(Color(0xFF2B3316)).padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Column(Modifier.weight(1f)) {
            Text(stringResource(title), fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = C.Lime)
            Text(stringResource(text), fontSize = 13.sp, color = C.Text)
            if (onKeep != null) {
                Text(
                    stringResource(R.string.main_keep_plan), fontSize = 13.sp, color = C.Muted,
                    modifier = Modifier.clickable(enabled = busy == null, onClick = onKeep).padding(vertical = 8.dp),
                )
            }
        }
        Box(
            Modifier.clip(RoundedCornerShape(12.dp)).background(if (busy == null) C.Lime else C.Card2).clickable(enabled = busy == null, onClick = onRegenerate).padding(horizontal = 14.dp, vertical = 10.dp),
        ) { Text(busy ?: stringResource(R.string.main_regenerate), fontSize = 14.sp, fontWeight = FontWeight.Bold, color = if (busy == null) C.Bg else C.Muted) }
    }
}
