package com.WCLTeam.WonderCraftLauncher.game

import com.WCL.launcher.core.launch.LaunchConfig
import com.WCL.launcher.core.launch.LaunchPlan
import com.WCL.launcher.core.launch.LaunchPlanner

/**
 * 壳侧通过核心 [LaunchPlanner.from] 获得 [LaunchPlan]。
 * 用户可见预检文案由 [WclLaunchPreflight] 给出（缺少 Java / 渲染器库 / 主类或类路径），
 * 不将核心的英文异常原文直接展示给用户。
 */
object WclLaunchPlanner {
    fun from(config: LaunchConfig): LaunchPlan = LaunchPlanner.from(config)
}

object WclLaunchMessages {
    const val MISSING_PACKET = "未收到启动配置，无法启动游戏。"
    const val MISSING_JAVA = "未找到 Java 运行时，无法启动游戏。"
    const val MISSING_RENDERER = "未找到所选渲染器库，无法启动游戏。"
    const val MISSING_MAIN_OR_CP = "缺少主类或类路径，无法启动游戏。"

    /** 下载中断或文件损坏：给出数量和第一个文件名，并提示补救方法。 */
    fun brokenFiles(count: Int, first: String): String =
        "游戏文件缺失或已损坏（共 $count 个，如 $first）。可能是下载被中断所致，请在“下载”页面重新安装该版本，缺失文件将自动补全。"
    const val NOT_YET_WIRED = "游戏执行尚未接线。"

    fun jvmBridgeMissing(gameLogFile: String): String =
        "游戏执行桥尚未就绪，无法启动 Java 虚拟机。启动配置已就绪，日志已写入 $gameLogFile。"
}

/**
 * 预检：缺少 Java 运行时、渲染器库、主类/类路径时给出明确失败。
 * 探测函数由调用方注入，便于夹具验证，也便于安卓侧将内置 JRE 视为可用。
 */
object WclLaunchPreflight {
    data class Env(
        val javaAvailable: (javaPath: String?) -> Boolean,
        val rendererLibAvailable: (rendererId: String?) -> Boolean,
        val mainClassPresent: (mainClass: String) -> Boolean = { it.trim().isNotEmpty() },
        val classpathPresent: (classpath: List<String>) -> Boolean = { it.isNotEmpty() },
        /** 返回类路径中缺失或损坏的文件名；默认不检查（供夹具使用）。 */
        val brokenFiles: (classpath: List<String>) -> List<String> = { emptyList() },
    )

    sealed class Result {
        data class Ok(val plan: LaunchPlan) : Result()
        data class Err(val message: String) : Result()
    }

    fun check(plan: LaunchPlan, env: Env): Result {
        if (!env.javaAvailable(plan.javaPath)) {
            return Result.Err(WclLaunchMessages.MISSING_JAVA)
        }
        if (!env.rendererLibAvailable(plan.rendererId)) {
            return Result.Err(WclLaunchMessages.MISSING_RENDERER)
        }
        if (!env.mainClassPresent(plan.mainClass) || !env.classpathPresent(plan.classpath)) {
            return Result.Err(WclLaunchMessages.MISSING_MAIN_OR_CP)
        }
        val broken = env.brokenFiles(plan.classpath)
        if (broken.isNotEmpty()) {
            return Result.Err(WclLaunchMessages.brokenFiles(broken.size, broken.first()))
        }
        return Result.Ok(plan)
    }
}
