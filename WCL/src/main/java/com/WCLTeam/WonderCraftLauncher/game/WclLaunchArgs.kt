package com.WCLTeam.WonderCraftLauncher.game

import com.WCL.launcher.core.launch.LaunchPlan
import java.io.File

/**
 * 由 [LaunchPlan] 生成传递给 JLI_Launch 的参数表（含 java 可执行文件）。
 * 不依赖 Android SDK，便于夹具验证。
 */
object WclLaunchArgs {
    fun rebase(plan: LaunchPlan, libraryPath: String): List<String> {
        val javaExe = plan.javaPath?.trim().orEmpty()
        val args = ArrayList<String>()
        if (javaExe.isNotEmpty()) {
            args += javaExe
        }
        var hasCp = false
        for (raw in plan.jvmArgs) {
            var a = raw
            if (a.contains("-Djava.library.path")) {
                a = "-Djava.library.path=$libraryPath"
            }
            a = a.replace("\${natives_directory}", libraryPath)
            if (a == "-cp" || a == "-classpath" || a.startsWith("-cp=") || a.startsWith("-classpath=")) {
                hasCp = true
            }
            args += a
        }
        if (!hasCp && plan.classpath.any { it.isNotBlank() }) {
            args += "-cp"
            args += plan.classpath.filter { it.isNotBlank() }.joinToString(File.pathSeparator)
        }
        if (plan.mainClass.isNotBlank()) {
            args += plan.mainClass
        }
        for (raw in plan.gameArgs) {
            args += raw.replace("\${natives_directory}", libraryPath)
        }
        return args
    }
}
