package com.WCLTeam.WonderCraftLauncher.util

import android.content.Context
import android.os.Build
import android.view.Window
import android.view.WindowManager

/**
 * 壳侧主题偏好：刘海设置保存在 prefs 中。最小实现，不移植上游 ThemeEngine/ThemeData。
 */
object WclTheme {
    const val PREFS = "wcl_shell_settings"
    private const val KEY_FULLSCREEN = "ignore_cutout"

    @Volatile
    private var ready: Boolean = false

    fun setup(context: Context) {
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        ready = true
    }

    fun isReady(): Boolean = ready

    fun fullscreen(context: Context): Boolean =
        prefs(context).getBoolean(KEY_FULLSCREEN, false)

    fun setFullscreen(context: Context, checked: Boolean) {
        prefs(context).edit().putBoolean(KEY_FULLSCREEN, checked).apply()
    }

    /** 游戏窗口是否延伸至挖孔/刘海两侧。 */
    fun applyCutout(window: Window) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.P) return
        window.attributes = window.attributes.apply {
            layoutInDisplayCutoutMode = if (fullscreen(window.context)) {
                WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            } else {
                WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_NEVER
            }
        }
    }

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
}
