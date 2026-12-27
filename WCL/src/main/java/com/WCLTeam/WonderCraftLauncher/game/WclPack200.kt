package com.WCLTeam.WonderCraftLauncher.game

import android.util.Log
import java.io.File

/**
 * 使用 APK 内的 libunpack200.so 将 JRE 中的 .pack 解包为 .jar。
 * 思路参考既有启动器的运行时安装，实现已在 WCL 执行路径下重写。
 */
object WclPack200 {
    private const val TAG = "WclPack200"

    fun unpack(nativeLibraryDir: String, dir: String) {
        val base = File(dir)
        if (!base.exists()) return
        val unpack200 = File(nativeLibraryDir, "libunpack200.so")
        if (!unpack200.isFile) {
            Log.w(TAG, "libunpack200.so missing under $nativeLibraryDir")
            return
        }
        base.walkTopDown().filter { it.isFile && it.name.endsWith(".pack") }.forEach { pack ->
            val out = File(pack.absolutePath.removeSuffix(".pack"))
            try {
                val process = ProcessBuilder(unpack200.absolutePath, "-r", pack.absolutePath, out.absolutePath)
                    .directory(File(nativeLibraryDir))
                    .redirectErrorStream(true)
                    .start()
                val code = process.waitFor()
                if (code != 0) {
                    Log.w(TAG, "unpack200 exit=$code for ${pack.absolutePath}")
                }
            } catch (t: Throwable) {
                Log.w(TAG, "unpack200 failed for ${pack.absolutePath}: ${t.message}")
            }
        }
    }
}
