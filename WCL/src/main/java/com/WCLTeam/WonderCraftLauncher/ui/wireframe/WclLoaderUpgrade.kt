package com.WCLTeam.WonderCraftLauncher.ui.wireframe

import android.content.Context
import com.WCL.launcher.core.LauncherCore
import com.WCL.launcher.core.loader.FabricInstalled
import com.WCL.launcher.core.loader.FabricLoaderVersion
import com.WCL.launcher.core.loader.FabricUpgrade
import com.WCL.launcher.core.path.PathLayout
import com.WCL.launcher.core.version.VersionJson
import com.WCLTeam.WonderCraftLauncher.util.WclInstallSteps
import com.WCLTeam.WonderCraftLauncher.util.WclStorageAccess
import com.WCLTeam.WonderCraftLauncher.util.WclTasks
import java.io.File
import kotlinx.coroutines.runBlocking

/** 版本设置页中的“修改”功能：为已安装版本更换 Fabric Loader，其余内容保持不变。除 [describe] 外均须在 IO 线程调用。 */
object WclLoaderUpgrade {
    enum class Kind(val label: String) { Vanilla("原版"), Fabric("Fabric"), Forge("Forge"), NeoForge("NeoForge"), OptiFine("OptiFine"), Unknown("未知") }

    data class Description(
        val kind: Kind,
        val loaderVersion: String?,
        val gameVersion: String?,
    )

    private fun layout(): PathLayout =
        WclCoreBridge.layoutOrNull() ?: com.WCLTeam.WonderCraftLauncher.util.WclInstalledVersions.androidLayout()

    /** 读取版本 json 以判断版本类型；无法读取时为 [Kind.Unknown]。 */
    fun describe(versionId: String): Description {
        val text = runCatching { File(layout().versionJson(versionId)).readText() }.getOrNull()
            ?: return Description(Kind.Unknown, null, null)
        FabricUpgrade.detect(text)?.let { return Description(Kind.Fabric, it.loaderVersion, it.gameVersion) }
        val parsed = runCatching { VersionJson.parse(text) }.getOrNull()
            ?: return Description(Kind.Unknown, null, null)
        val game = parsed.inheritsFrom?.takeIf { it.isNotBlank() } ?: parsed.clientVersion ?: parsed.id
        val names = parsed.libraries.map { it.name }
        val kind = when {
            names.any { it.startsWith("net.neoforged:") } -> Kind.NeoForge
            names.any { it.startsWith("net.minecraftforge:") } -> Kind.Forge
            names.any { it.startsWith("optifine:") || it.startsWith("net.optifine:") } -> Kind.OptiFine
            else -> Kind.Vanilla
        }
        return Description(kind, null, game)
    }

    /** 该游戏版本可用的 Fabric Loader，较新的在前。 */
    fun targets(context: Context, gameVersion: String): List<FabricLoaderVersion> =
        WclInstallerBridge.fabricVersions(context, gameVersion)

    /**
     * 将 [versionId] 的 Fabric Loader 更换为 [target]。
     * 先下载新加载器的全部文件，全部成功后才修改版本 json（修改前会备份），因此中途失败不会留下不完整的版本。
     * 返回成功时需要显示的提示信息。
     */
    fun upgrade(context: Context, versionId: String, target: String, onProgress: (String) -> Unit): String {
        check(WclStorageAccess.hasAccess(context)) { WclStorageAccess.missingAccessMessage() }
        WclCoreBridge.ensure(context)
        if (WclCoreBridge.usingFixture) WclCoreBridge.switchMode(context, useFixture = false)
        val core: LauncherCore = WclCoreBridge.coreOrNull() ?: error("启动器核心未就绪")
        val layout = layout()
        val jsonFile = File(layout.versionJson(versionId))
        check(jsonFile.isFile) { "未找到版本文件：${jsonFile.path}" }
        val text = jsonFile.readText()
        val now: FabricInstalled = FabricUpgrade.detect(text) ?: error("该版本不包含 Fabric Loader，无法修改。")
        val game = now.gameVersion ?: error("无法读取该版本对应的游戏版本。")
        check(target != now.loaderVersion) { "当前已是 Fabric Loader $target。" }

        WclTasks.plan(
            listOf(
                WclTasks.Step(STEP_INFO, 1),
                WclTasks.Step(WclInstallSteps.LOADER_LIBRARIES, 8),
                WclTasks.Step(STEP_WRITE, 1),
            ),
        )
        onProgress("正在获取 Fabric Loader $target 的信息…")
        WclTasks.step(STEP_INFO)
        val meta = core.fabricMeta() ?: error("启动器核心缺少网络客户端")
        val newProfile = runBlocking { meta.profileJson(game, target) }
        val oldProfile = runCatching { runBlocking { meta.profileJson(game, now.loaderVersion) } }.getOrNull()
        val merged = FabricUpgrade.merge(text, oldProfile, newProfile)

        onProgress("正在下载 Fabric Loader $target…")
        WclTasks.step(WclInstallSteps.LOADER_LIBRARIES)
        val failures = runBlocking {
            core.gameInstaller(downloadAssetObjects = false)
                .downloadLibraries(VersionJson.libraries(newProfile), layout) { p ->
                    if (p.total > 0) {
                        WclTasks.step(WclInstallSteps.LOADER_LIBRARIES, p.completed.toFloat() / p.total, p.total - p.completed)
                    }
                }
        }
        if (failures.isNotEmpty()) {
            error("有 ${failures.size} 个文件下载失败，版本未被修改，请重试。\n" + failures.take(3).joinToString("\n"))
        }

        onProgress("正在更新版本文件…")
        WclTasks.step(STEP_WRITE)
        val backup = File(jsonFile.path + ".bak")
        jsonFile.copyTo(backup, overwrite = true)
        val tmp = File(jsonFile.path + ".part")
        tmp.writeText(merged)
        check(tmp.renameTo(jsonFile)) { "无法写入 ${jsonFile.name}" }
        // 主 jar 是游戏本体的副本，更换加载器时无需改动；若缺失则从原版补回
        val jar = File(layout.clientJar(versionId))
        if (!jar.isFile) {
            val parentJar = File(layout.clientJar(game))
            if (parentJar.isFile) parentJar.copyTo(jar, overwrite = true)
        }
        return "$versionId：Fabric Loader ${now.loaderVersion} → $target"
    }

    private const val STEP_INFO = "获取加载器信息"
    private const val STEP_WRITE = "更新版本文件"
}
