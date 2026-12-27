package com.WCLTeam.WonderCraftLauncher.ui.wireframe

import android.content.Context
import com.WCL.launcher.core.LauncherCore
import com.WCL.launcher.core.download.DownloadRequest
import com.WCL.launcher.core.download.DownloadResult
import com.WCL.launcher.core.path.PathLayout
import com.WCL.launcher.core.version.VersionJson
import com.WCLTeam.WonderCraftLauncher.game.WclInstallerService
import com.WCLTeam.WonderCraftLauncher.game.WclJreInstaller
import com.WCLTeam.WonderCraftLauncher.util.WclInstallSteps
import com.WCLTeam.WonderCraftLauncher.util.WclOfficialInstall
import com.WCLTeam.WonderCraftLauncher.util.WclTasks
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.zip.ZipFile

/**
 * 单独安装 OptiFine：原版 + OptiFine 库 + launchwrapper。
 * 使用安装包自带的 `optifine.Patcher`，在手机上将原版客户端处理为 OptiFine 库。
 */
internal object WclOptiFineInstaller {
    const val STEP_DOWNLOAD = "下载 OptiFine"
    const val STEP_PATCH = "为游戏打补丁"

    private const val LEGACY_WRAPPER = "1.12"

    /** 日志中会列出数百个类名（其中包含 `ParseException.class`），因此仅识别行首的报错。 */
    private val JAVA_ERROR = Regex("(?m)^(Exception in thread|Error:|[a-z]+(\\.[a-z]+)+\\.\\w*(Exception|Error)\\b)")

    suspend fun install(
        context: Context,
        core: LauncherCore,
        layout: PathLayout,
        gameVersion: String,
        name: String,
        label: String,
        onProgress: (String) -> Unit,
    ) {
        val meta = core.optiFineMeta() ?: error("启动器核心缺少网络客户端")
        val version = meta.versions(gameVersion).firstOrNull { it.label == label }
            ?: error("未找到 OptiFine $label")

        onProgress("正在下载 OptiFine…")
        WclTasks.step(STEP_DOWNLOAD)
        val jar = File(context.cacheDir, "optifine-installer.jar")
        jar.delete()
        val downloaded = core.downloader.download(
            DownloadRequest(url = version.downloadUrl, destPath = jar.absolutePath),
            WclInstallSteps.file(STEP_DOWNLOAD),
        )
        if (downloaded is DownloadResult.Failed) error("OptiFine 下载失败：${downloaded.message}")

        onProgress("正在安装原版 $gameVersion…")
        val installer = core.gameInstaller()
        val tracker = WclInstallSteps()
        val vanilla = installer.install(gameVersion, layout) {
            tracker.onInstall(it)
            onProgress(WclOfficialInstall.formatProgress(it))
        }
        if (vanilla.failures.isNotEmpty()) error("原版有 ${vanilla.failures.size} 个文件下载失败，请重试。")

        val id = "${gameVersion}_$label"
        val path = "optifine/OptiFine/$id/OptiFine-$id.jar"
        val target = File(layout.libraryFile(path))
        target.parentFile?.mkdirs()
        val libraries = JSONArray().put(library("optifine:OptiFine:$id", path, ""))

        val hasPatcher = ZipFile(jar).use { zip ->
            fun entry(entryName: String) = zip.getEntry(entryName)
            check(entry("optifine/OptiFineTweaker.class") != null) { "该 OptiFine 版本过旧，暂不支持单独安装。" }
            val wrapper = entry("launchwrapper-of.txt")
                ?.let { zip.getInputStream(it).bufferedReader().readText().trim() }
            if (wrapper != null) {
                require(wrapper.matches(Regex("[0-9.]+"))) { "安装包内容异常" }
                val wrapperPath = "optifine/launchwrapper-of/$wrapper/launchwrapper-of-$wrapper.jar"
                val source = entry("launchwrapper-of-$wrapper.jar") ?: error("安装包缺少 launchwrapper")
                val file = File(layout.libraryFile(wrapperPath))
                file.parentFile?.mkdirs()
                zip.getInputStream(source).use { input -> file.outputStream().use { input.copyTo(it) } }
                libraries.put(library("optifine:launchwrapper-of:$wrapper", wrapperPath, ""))
            } else {
                // 旧版本使用 Mojang 的 launchwrapper，该组件还依赖 asm
                for ((group, artifact, v) in listOf(
                    Triple("net.minecraft", "launchwrapper", LEGACY_WRAPPER),
                    Triple("org.ow2.asm", "asm-debug-all", "5.2"),
                )) {
                    val file = "${group.replace('.', '/')}/$artifact/$v/$artifact-$v.jar"
                    val host = if (group == "net.minecraft") "https://libraries.minecraft.net" else "https://maven.fabricmc.net"
                    libraries.put(library("$group:$artifact:$v", file, "$host/$file"))
                }
            }
            entry("optifine/Patcher.class") != null
        }

        WclTasks.step(STEP_PATCH)
        if (hasPatcher) {
            patch(context, layout, gameVersion, jar, target, onProgress)
        } else {
            jar.copyTo(target, overwrite = true)
        }

        onProgress("正在整理版本…")
        WclTasks.step(WclInstallerBridge.STEP_FINISH)
        val json = JSONObject()
            .put("id", name)
            .put("inheritsFrom", gameVersion)
            .put("type", "release")
            .put("mainClass", "net.minecraft.launchwrapper.Launch")
            .put("libraries", libraries)
            .put(
                "arguments",
                JSONObject().put("game", JSONArray().put("--tweakClass").put("optifine.OptiFineTweaker")),
            )
        val result = installer.installFromJson(name, VersionJson.rename(json.toString(), name, gameVersion), layout) {
            onProgress(WclOfficialInstall.formatProgress(it))
        }
        if (result.failures.isNotEmpty()) {
            File(layout.versionJson(name)).delete()
            error("有 ${result.failures.size} 个文件下载失败，请重试。\n" + result.failures.take(3).joinToString("\n"))
        }
        jar.delete()
    }

    private fun library(name: String, path: String, url: String) = JSONObject()
        .put("name", name)
        .put("downloads", JSONObject().put("artifact", JSONObject().put("path", path).put("url", url)))

    private fun patch(
        context: Context,
        layout: PathLayout,
        gameVersion: String,
        jar: File,
        target: File,
        onProgress: (String) -> Unit,
    ) {
        val java = when (val r = WclJreInstaller.ensureJava(context, gameVersion, null)) {
            is WclJreInstaller.Result.Ok -> r.javaHome
            is WclJreInstaller.Result.Err -> error(r.message)
        }
        val partial = File(target.path + ".tmp")
        partial.delete()
        val log = File(layout.logDir, "installer.log")
        WclInstallerService.run(
            context,
            java,
            listOf(
                "-Xmx1G", "-cp", jar.absolutePath, "optifine.Patcher",
                layout.clientJar(gameVersion), jar.absolutePath, partial.absolutePath,
            ),
            File(layout.gameDir),
            log,
        ) { onProgress("正在为游戏打 OptiFine 补丁…") }
        val output = runCatching { log.readText() }.getOrDefault("")
        if (partial.length() == 0L || JAVA_ERROR.containsMatchIn(output)) {
            partial.delete()
            error("OptiFine 打补丁失败，完整日志：${log.path}")
        }
        check(partial.renameTo(target)) { "无法保存 OptiFine" }
    }
}
