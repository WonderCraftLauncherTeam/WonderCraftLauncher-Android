package com.WCLTeam.WonderCraftLauncher.util;

import java.io.File;
import java.io.FileWriter;

/**
 * 输入链路诊断：仅记录前 120 行，写入日志目录下的 wcl-input.log（导出日志时一并包含）。
 * 部分手机（如荣耀）不允许应用读取自身的 logcat，只能写入文件。
 */
public final class WclInputDebug {
    private static final int LIMIT = 120;
    private static int count;
    private static File file;

    private WclInputDebug() {
    }

    public static synchronized void log(String message) {
        if (count >= LIMIT) return;
        try {
            if (file == null) {
                file = new File(WclPaths.INSTANCE.androidLayout().getLogDir(), "wcl-input.log");
                file.getParentFile().mkdirs();
                file.delete();
            }
            count++;
            try (FileWriter w = new FileWriter(file, true)) {
                w.write(System.currentTimeMillis() % 1000000 + " " + message + "\n");
            }
        } catch (Throwable ignored) {
        }
    }
}
