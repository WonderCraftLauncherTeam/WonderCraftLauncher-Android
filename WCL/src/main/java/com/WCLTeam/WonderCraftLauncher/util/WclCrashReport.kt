package com.WCLTeam.WonderCraftLauncher.util

import android.app.ActivityManager
import android.app.ApplicationExitInfo
import android.content.Context
import android.os.Build
import android.util.Log
import com.WCL.launcher.core.diagnostics.CrashAnalyzer
import java.io.File

/**
 * 游戏运行于独立进程，出错时整个进程直接结束，界面来不及提示。
 * 因此在游戏进程退出前写入记录，启动器回到前台时读取并弹窗提示。
 */
object WclCrashReport {
    private const val TAG = "WclCrashReport"
    private const val TAIL_BYTES = 200_000L

    data class Crash(val title: String, val advice: String, val detail: String)

    // 跨进程读写使用普通文件：SharedPreferences 在另一个进程中读到的是缓存的旧值
    private fun exitFile(context: Context) = File(context.filesDir, "game-exit.txt")
    private fun launchFile(context: Context) = File(context.filesDir, "game-launch.txt")
    private fun seenFile(context: Context) = File(context.filesDir, "game-exit-seen.txt")

    /** 游戏进程：启动 JVM 前调用。 */
    fun onLaunch(context: Context, versionId: String, logPath: String) {
        runCatching {
            exitFile(context).delete()
            launchFile(context).writeText("$versionId\n$logPath")
        }.onFailure { Log.w(TAG, "cannot record launch", it) }
    }

    /** 游戏进程：JVM 以非 0 退出码结束时调用，必须同步写入完成。 */
    fun onAbnormalExit(context: Context, code: Int) {
        runCatching { exitFile(context).writeText(code.toString()) }
            .onFailure { Log.w(TAG, "cannot record exit", it) }
    }

    /** 启动器进程：存在尚未提示的崩溃记录时返回该记录，仅返回一次。读取文件时会阻塞。 */
    fun consume(context: Context): Crash? {
        val launch = launchFile(context).takeIf { it.isFile }?.readLines().orEmpty()
        val versionId = launch.getOrNull(0).orEmpty()
        val logPath = launch.getOrNull(1).orEmpty()

        val code = exitFile(context).takeIf { it.isFile }?.readText()?.trim()?.toIntOrNull()
        exitFile(context).delete()
        val system = systemExit(context)
        val reason = when {
            code != null -> "退出码 $code"
            system != null -> system
            else -> return null
        }

        val report = CrashAnalyzer.analyze(tail(File(logPath)))
        val advice = if (system == LOW_MEMORY) "设备内存不足，系统已结束游戏进程。请调低该版本的内存分配，或关闭后台应用。" else report.advice
        return Crash(
            title = "游戏异常退出（$reason）",
            advice = advice,
            detail = buildString {
                if (versionId.isNotEmpty()) append("版本：$versionId\n")
                report.excerpt.forEach { append(it).append('\n') }
                append("完整日志：").append(logPath)
            },
        )
    }

    private const val LOW_MEMORY = "内存不足"

    /** 原生层崩溃或被系统终止时没有任何回调，只能向系统查询。Android 11 起支持。 */
    private fun systemExit(context: Context): String? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return null
        val manager = context.getSystemService(ActivityManager::class.java) ?: return null
        // 游戏运行于默认进程（进程名即包名）
        val last = manager.getHistoricalProcessExitReasons(context.packageName, 0, 10)
            .firstOrNull { it.processName == context.packageName } ?: return null
        val seen = seenFile(context).takeIf { it.isFile }?.readText()?.toLongOrNull()
        seenFile(context).writeText(last.timestamp.toString())
        // 首次运行时没有记录，历史崩溃不予提示
        if (seen == null || last.timestamp <= seen) return null
        return when (last.reason) {
            ApplicationExitInfo.REASON_CRASH, ApplicationExitInfo.REASON_CRASH_NATIVE -> "崩溃"
            ApplicationExitInfo.REASON_LOW_MEMORY -> LOW_MEMORY
            ApplicationExitInfo.REASON_ANR -> "无响应"
            else -> null
        }
    }

    private fun tail(log: File): String = runCatching {
        log.inputStream().use { stream ->
            stream.skip((log.length() - TAIL_BYTES).coerceAtLeast(0))
            stream.readBytes().decodeToString()
        }
    }.getOrDefault("")
}
