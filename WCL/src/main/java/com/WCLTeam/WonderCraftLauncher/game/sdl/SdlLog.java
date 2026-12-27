package com.WCLTeam.WonderCraftLauncher.game.sdl;

import android.util.Log;

/** 供移植的 SDL 类使用的日志。 */
public final class SdlLog {
    private SdlLog() {
    }

    public static void info(String tag, String message, Throwable t) {
        Log.i(tag, message, t);
    }

    public static void warning(String tag, String message, Throwable t) {
        Log.w(tag, message, t);
    }

    public static void error(String tag, String message, Throwable t) {
        Log.e(tag, message, t);
    }
}
