package com.dlaczny.runningrhythms.widget

import com.dlaczny.runningrhythms.R

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.glance.ExperimentalGlanceApi
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.glance.GlanceId
import androidx.glance.GlanceModifier
import androidx.glance.action.clickable
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.GlanceAppWidgetReceiver
import androidx.glance.appwidget.action.actionStartActivity
import androidx.glance.appwidget.cornerRadius
import androidx.glance.appwidget.provideContent
import androidx.glance.background
import androidx.glance.layout.Alignment
import androidx.glance.layout.Box
import androidx.glance.layout.Column
import androidx.glance.layout.Row
import androidx.glance.layout.Spacer
import androidx.glance.layout.fillMaxSize
import androidx.glance.layout.fillMaxWidth
import androidx.glance.layout.height
import androidx.glance.layout.padding
import androidx.glance.layout.width
import androidx.glance.text.FontWeight
import androidx.glance.text.Text
import androidx.glance.text.TextStyle
import androidx.glance.unit.ColorProvider
import com.dlaczny.runningrhythms.MainActivity
import com.dlaczny.runningrhythms.ui.C
import com.dlaczny.runningrhythms.ui.typeLight
import com.dlaczny.runningrhythms.ui.typeTint

private fun cp(c: Color) = ColorProvider(c)
private fun txt(c: Color, size: Int, bold: Boolean = false) =
    TextStyle(color = cp(c), fontSize = size.sp, fontWeight = if (bold) FontWeight.Bold else FontWeight.Normal)

private fun GlanceModifier.card(context: Context, bg: Color) = this.fillMaxSize().background(cp(bg)).cornerRadius(26.dp).padding(16.dp)
    .clickable(actionStartActivity(android.content.Intent(context, MainActivity::class.java)))

/** 4×2: the next three workouts and how far the week has got. */
class UpcomingWidget : GlanceAppWidget() {
    override suspend fun provideGlance(context: Context, id: GlanceId) {
        val data = loadWidgetData(context)
        provideContent { Content(context, data, false) }
    }

    @ExperimentalGlanceApi
    override suspend fun providePreview(context: Context, widgetCategory: Int) {
        provideContent { Content(context, sampleWidgetData(), true) }
    }

    @Composable
    private fun Content(context: Context, data: WidgetData, preview: Boolean) {
        run {
            Column(GlanceModifier.card(context, C.Bg), verticalAlignment = Alignment.Top) {
                Row(GlanceModifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text(context.getString(R.string.widget_upcoming_title), style = txt(C.Text, 13, true), modifier = GlanceModifier.defaultWeight())
                    weekProgress(data)?.let { Text(it, style = txt(C.Muted, 12)) }
                }
                Spacer(GlanceModifier.height(6.dp))
                when {
                    !data.hasPlan -> Text(context.getString(R.string.widget_no_plan_long), style = txt(C.Muted, 13))
                    data.rows.isEmpty() -> Text(context.getString(R.string.widget_no_workouts), style = txt(C.Muted, 13))
                    else -> data.rows.forEach { r ->
                        Row(
                            GlanceModifier.fillMaxWidth().padding(vertical = 3.dp, horizontal = 8.dp)
                                .let { if (r.isToday) it.background(cp(C.Card2)).cornerRadius(14.dp) else it },
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(GlanceModifier.width(40.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                                Text(r.dow.uppercase(), style = txt(if (r.isToday) C.Lime else C.Muted, 10, true))
                                Text(r.day, style = txt(C.Text, 15, true))
                            }
                            Spacer(GlanceModifier.width(8.dp))
                            Box(GlanceModifier.width(4.dp).height(30.dp).background(cp(r.color)).cornerRadius(2.dp)) {}
                            Spacer(GlanceModifier.width(10.dp))
                            Column(GlanceModifier.defaultWeight()) {
                                Text(r.title, style = txt(C.Text, 13, true), maxLines = 1)
                                Text(r.sub, style = txt(C.Muted, 11), maxLines = 1)
                            }
                        }
                    }
                }
            }
        }
    }
}

/** 2×2: today's workout. */
class TodayWidget : GlanceAppWidget() {
    override suspend fun provideGlance(context: Context, id: GlanceId) {
        val data = loadWidgetData(context)
        provideContent { Content(context, data, false) }
    }

    @ExperimentalGlanceApi
    override suspend fun providePreview(context: Context, widgetCategory: Int) {
        provideContent { Content(context, sampleWidgetData(), true) }
    }

    @Composable
    private fun Content(context: Context, data: WidgetData, preview: Boolean) {
        run {
            val t = data.today
            val bg = if (t != null) typeTint(t.type) else C.Card
            val accent = if (t != null) typeLight(t.type) else C.Muted
            Column(GlanceModifier.card(context, bg), verticalAlignment = Alignment.Top) {
                Text(context.getString(R.string.widget_today_label), style = txt(accent, 11, true))
                Spacer(GlanceModifier.defaultWeight())
                when {
                    !data.hasPlan -> Text(context.getString(R.string.widget_no_plan), style = txt(C.Text, 18, true))
                    t == null -> { Text(context.getString(R.string.widget_rest), style = txt(C.Text, 22, true)); Text(context.getString(R.string.widget_recovery), style = txt(C.Muted, 12)) }
                    else -> {
                        Text(t.title, style = txt(C.Text, 18, true), maxLines = 2)
                        Text(t.sub, style = txt(C.Muted, 12), maxLines = 1)
                    }
                }
                t?.status?.let { Spacer(GlanceModifier.height(4.dp)); Text(it, style = txt(C.GreenText, 11)) }
            }
        }
    }
}

/** 2×2: days to the next race. */
class CountdownWidget : GlanceAppWidget() {
    override suspend fun provideGlance(context: Context, id: GlanceId) {
        val data = loadWidgetData(context)
        provideContent { Content(context, data, false) }
    }

    @ExperimentalGlanceApi
    override suspend fun providePreview(context: Context, widgetCategory: Int) {
        provideContent { Content(context, sampleWidgetData(), true) }
    }

    @Composable
    private fun Content(context: Context, data: WidgetData, preview: Boolean) {
        run {
            Column(GlanceModifier.card(context, C.Bg), verticalAlignment = Alignment.Top) {
                Text(context.getString(R.string.widget_countdown_label), style = txt(C.Muted, 11, true))
                Spacer(GlanceModifier.defaultWeight())
                val cd = data.countdown
                if (cd == null) Text(context.getString(R.string.widget_no_race), style = txt(C.Text, 18, true))
                else {
                    Text(cd.days.toString(), style = txt(C.Lime, 40, true))
                    Text(if (cd.days == 0) context.getString(R.string.widget_race_day, cd.label) else context.resources.getQuantityString(R.plurals.widget_days_to, cd.days, cd.days, cd.label), style = txt(C.Muted, 12), maxLines = 1)
                }
            }
        }
    }
}

class UpcomingWidgetReceiver : GlanceAppWidgetReceiver() { override val glanceAppWidget: GlanceAppWidget = UpcomingWidget() }
class TodayWidgetReceiver : GlanceAppWidgetReceiver() { override val glanceAppWidget: GlanceAppWidget = TodayWidget() }
class CountdownWidgetReceiver : GlanceAppWidgetReceiver() { override val glanceAppWidget: GlanceAppWidget = CountdownWidget() }
