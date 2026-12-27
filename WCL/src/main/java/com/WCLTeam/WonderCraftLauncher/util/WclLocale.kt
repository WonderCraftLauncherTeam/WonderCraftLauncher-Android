package com.WCLTeam.WonderCraftLauncher.util

import android.content.Context
import android.content.res.Configuration
import android.os.Build
import java.util.Locale

/**
 * 壳侧语言：按 prefs 序号包装 Context。最小实现，不移植上游 LocaleUtils。
 */
object WclLocale {
    const val PREFS = "wcl_shell_settings"
    const val KEY_LANGUAGE = "language_index"

    private val locales: List<Locale?> = listOf(
        null, // 跟随系统
        Locale.ENGLISH,
        Locale.SIMPLIFIED_CHINESE,
        Locale("ru"),
        Locale("pt", "BR"),
        Locale("fa"),
        Locale("uk"),
        Locale.GERMAN,
        Locale("zh", "HK"),
        Locale.JAPANESE,
        Locale("tr"),
        Locale("zh", "TW"),
    )

    fun getLanguage(context: Context): Int =
        context.applicationContext
            .getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getInt(KEY_LANGUAGE, 0)
            .coerceIn(0, locales.lastIndex)

    fun changeLanguage(context: Context, index: Int) {
        val i = index.coerceIn(0, locales.lastIndex)
        context.applicationContext
            .getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit()
            .putInt(KEY_LANGUAGE, i)
            .apply()
    }

    fun wrap(context: Context): Context {
        val locale = locales.getOrNull(getLanguage(context)) ?: return context
        val config = Configuration(context.resources.configuration)
        if (Build.VERSION.SDK_INT >= 24) {
            config.setLocale(locale)
            return context.createConfigurationContext(config)
        }
        @Suppress("DEPRECATION")
        config.locale = locale
        @Suppress("DEPRECATION")
        context.resources.updateConfiguration(config, context.resources.displayMetrics)
        return context
    }
}
