package com.WCLTeam.WonderCraftLauncher.util

import com.WCL.launcher.core.download.DownloadProgress
import com.WCL.launcher.core.download.ProgressCallback
import com.WCL.launcher.core.install.GameInstaller

/** 安装任务的步骤名，以及核心安装进度到步骤的映射。每次安装使用一个实例。 */
class WclInstallSteps {
    private var vanillaDone = false

    fun onInstall(p: GameInstaller.InstallProgress) {
        when (p.phase) {
            "download" -> if (p.total == 1 && p.currentFile?.endsWith(".jar") == true && !vanillaDone) {
                val size = p.totalBytes ?: 0L
                val part = if (size > 0) p.bytesReceived.toFloat() / size else 0f
                WclTasks.step(CLIENT, part, if (part < 1f) 1 else 0)
            } else {
                // 原版阶段结束后下载的库属于加载器
                count(if (vanillaDone) LOADER_LIBRARIES else LIBRARIES, p)
            }
            "assets" -> count(ASSETS, p)
            // 原版没有需要解压的原生库时，不会上报 natives
            "natives", "done" -> vanillaDone = true
        }
    }

    private fun count(name: String, p: GameInstaller.InstallProgress) {
        if (p.total > 0) WclTasks.step(name, p.completed.toFloat() / p.total, p.total - p.completed)
    }

    companion object {
        const val CLIENT = "下载游戏主文件"
        const val LIBRARIES = "下载依赖库"
        const val ASSETS = "下载资源文件"
        const val LOADER_LIBRARIES = "下载加载器依赖库"

        val vanilla = listOf(
            WclTasks.Step(CLIENT, 10),
            WclTasks.Step(LIBRARIES, 20),
            WclTasks.Step(ASSETS, 60),
        )

        /** 将单个文件的下载进度映射到对应步骤。 */
        fun file(name: String) = ProgressCallback { p: DownloadProgress ->
            p.fraction?.let { WclTasks.step(name, it, 1) }
        }
    }
}
