package com.dlaczny.runningrhythms

import android.content.Context
import androidx.annotation.ArrayRes
import androidx.annotation.PluralsRes
import androidx.annotation.StringRes
import com.dlaczny.runningrhythms.domain.Lang
import java.util.Locale

/**
 * Texts for code that has no Compose scope (view model, widgets, replanning, notifications).
 * Backed by the application context, so it follows the phone's language (or the per-app language).
 */
object Txt {
    private lateinit var app: Context

    fun init(context: Context) { app = context.applicationContext }

    fun s(@StringRes id: Int, vararg args: Any): String = app.getString(id, *args)

    fun n(@PluralsRes id: Int, count: Int, vararg args: Any): String = app.resources.getQuantityString(id, count, *args)

    fun list(@ArrayRes id: Int): List<String> = app.resources.getStringArray(id).asList()
}

/** The language of the phone (or of the app, when set per app) as a domain [Lang]; English for anything unsupported. */
fun currentLang(): Lang = Lang.fromTag(Locale.getDefault().language)
