package com.WCLTeam.WonderCraftLauncher.util

import android.util.Log
import java.io.File

/**
 * 首次启动前为游戏的 options.txt 补充默认值：跳过“欢迎进入 Minecraft”的辅助功能引导页，并将界面语言设为中文（可在设置中关闭）。
 * 仅在文件中尚无该项时写入，用户已修改的内容不会被覆盖。
 */
object WclGameOptions {
    private const val TAG = "WclGameOptions"

    fun applyDefaults(workingDir: String, chinese: Boolean) {
        val defaults = linkedMapOf("onboardAccessibility" to "false")
        if (chinese) defaults["lang"] = "zh_cn"
        runCatching {
            val dir = File(workingDir)
            if (!dir.isDirectory) return
            val file = File(dir, "options.txt")
            val lines = if (file.isFile) file.readLines().toMutableList() else mutableListOf()
            val present = lines.mapNotNull { it.substringBefore(':', "").takeIf { k -> k.isNotEmpty() } }.toSet()
            var changed = false
            defaults.forEach { (key, value) ->
                if (key !in present) {
                    lines += "$key:$value"
                    changed = true
                }
            }
            if (changed) file.writeText(lines.joinToString("\n") + "\n")
        }.onFailure { Log.w(TAG, "apply defaults failed: ${it.message}") }
    }
}
