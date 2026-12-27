package com.WCLTeam.WonderCraftLauncher.ui.wireframe

import android.content.Context
import android.util.Log
import com.WCLTeam.WonderCraftLauncher.util.WclInstallSteps
import com.WCLTeam.WonderCraftLauncher.util.WclOfficialInstall
import com.WCLTeam.WonderCraftLauncher.util.WclTasks
import com.WCLTeam.WonderCraftLauncher.util.WclPaths
import com.WCLTeam.WonderCraftLauncher.util.WclStorageAccess
import com.WCL.launcher.core.LauncherCore
import com.WCL.launcher.core.download.DownloadRequest
import com.WCL.launcher.core.download.DownloadResult
import com.WCL.launcher.core.install.GameInstaller
import com.WCL.launcher.core.loader.FabricLoaderVersion
import com.WCL.launcher.core.loader.ForgeMeta
import com.WCL.launcher.core.path.PathLayout
import com.WCLTeam.WonderCraftLauncher.game.WclInstallerService
import com.WCLTeam.WonderCraftLauncher.game.WclJreInstaller
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream
import org.json.JSONObject
import com.WCL.launcher.core.mods.ModFile
import com.WCL.launcher.core.mods.ModsFolder
import com.WCL.launcher.core.path.WclAndroidPathLayoutFactory
import com.WCL.launcher.core.version.InstalledVersionIndex
import com.WCL.launcher.core.version.VersionJson
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking

enum class LoaderKind { Fabric, Forge, NeoForge, OptiFine }

data class LoaderChoice(val kind: LoaderKind, val version: String)

/** 安装页所需的数据，以及“原版 + 加载器”的一次性安装。除 [gameVersionOf] 外均须在 IO 线程调用。 */
object WclInstallerBridge {
    const val TAG = "WclInstall"

    /** 已安装版本实际对应的游戏版本；版本名可以修改，因此不能根据名称推断。 */
    fun gameVersionOf(versionId: String): String {
        val layout = WclAndroidPathLayoutFactory().create(WclPaths.EXTERNAL_ROOT)
        return runCatching { InstalledVersionIndex().inspect(versionId, layout).gameVersion }
            .getOrNull() ?: versionId
    }

    /** 当前选中版本对应的游戏版本；没有已安装版本时使用 [fallbackLatest]。 */
    fun resolveGameVersion(context: Context, fallbackLatest: String?): String? {
        WclDirectLaunch.ensureConfigBlocking(context)?.let { Log.w(TAG, "ensureConfig: $it") }
        val installed = WclDirectLaunch.resolveInstalledVersionId(context)
        if (!installed.isNullOrEmpty()) return gameVersionOf(installed)
        return fallbackLatest?.takeIf { it.isNotEmpty() }
    }

    fun fabricVersions(context: Context, gameVersion: String): List<FabricLoaderVersion> {
        val meta = core(context).fabricMeta() ?: error("启动器核心缺少网络客户端")
        return runBlocking { meta.loaderVersions(gameVersion) }
    }

    /** [kind] 为 Forge 或 NeoForge 时的可用版本，较新的在前。 */
    fun forgeVersions(context: Context, kind: LoaderKind, gameVersion: String): List<String> {
        val meta = core(context).forgeMeta() ?: error("启动器核心缺少网络客户端")
        return runBlocking {
            if (kind == LoaderKind.NeoForge) meta.neoForgeVersions(gameVersion) else meta.forgeVersions(gameVersion)
        }
    }

    /** 可单独安装的 OptiFine 版本，正式版在前。 */
    fun optiFineVersions(context: Context, gameVersion: String): List<String> {
        val meta = core(context).optiFineMeta() ?: error("启动器核心缺少网络客户端")
        return runBlocking { meta.versions(gameVersion) }.map { it.label }
    }

    fun fabricApiVersions(context: Context, gameVersion: String): List<ModFile> {
        val api = core(context).modrinth() ?: error("启动器核心缺少网络客户端")
        return runBlocking { api.versions("fabric-api", gameVersion) }
    }

    /** 安装为名为 [name] 的版本。[loader] 为 null 表示纯原版。 */
    fun install(
        context: Context,
        gameVersion: String,
        name: String,
        loader: LoaderChoice?,
        fabricApi: ModFile?,
        onProgress: (String) -> Unit,
        plan: Boolean = true,
    ) {
        check(WclStorageAccess.hasAccess(context)) { WclStorageAccess.missingAccessMessage() }
        // 整合包已将这些步骤列入其自身的计划
        if (plan) WclTasks.plan(steps(loader?.kind, fabricApi != null))
        val core = core(context)
        val layout = WclCoreBridge.layoutOrNull() ?: error("数据目录未就绪")
        runBlocking {
            check(name.isNotBlank() && name != "." && name != ".." && name.none { it in "/\\:*?\"<>|" }) {
                "版本名不能为空，也不能包含 / \\ : * ? \" < > |"
            }
            val json = File(layout.versionJson(name))
            check(!json.isFile) { "名为“$name”的版本已存在，请更换名称。" }
            check(name == gameVersion || core.versions.findById(name) == null) {
                "“$name”是另一个官方版本号，请更换名称。"
            }
            check(loader == null || name != gameVersion) { "安装加载器时，版本名不能与原版版本号相同。" }

            if (loader?.kind == LoaderKind.OptiFine) {
                WclOptiFineInstaller.install(context, core, layout, gameVersion, name, loader.version, onProgress)
                return@runBlocking
            }
            if (loader != null && loader.kind != LoaderKind.Fabric) {
                installForge(context, core, layout, gameVersion, name, loader, onProgress)
                return@runBlocking
            }
            val fabric = loader?.version

            onProgress("正在获取版本信息…")
            val text = if (fabric != null) {
                val meta = core.fabricMeta() ?: error("启动器核心缺少网络客户端")
                meta.profileJson(gameVersion, fabric)
            } else {
                core.versions.fetchVersionJson(gameVersion) ?: error("版本清单中不包含 $gameVersion")
            }
            val tracker = WclInstallSteps()
            // Fabric API 体积很小，与游戏文件同时下载，避免排在最后单独等待
            val apiJob = fabricApi?.let { api ->
                async(Dispatchers.IO) {
                    runCatching { ModsFolder("${layout.versionDir(name)}/mods").install(listOf(api), core.downloader) {} }
                }
            }
            val result = try {
                core.gameInstaller()
                    .installFromJson(name, VersionJson.rename(text, name, gameVersion), layout) { p ->
                        tracker.onInstall(p)
                        onProgress(WclOfficialInstall.formatProgress(p))
                    }
            } catch (t: Throwable) {
                apiJob?.cancel()
                throw t
            }
            if (result.failures.isNotEmpty()) {
                apiJob?.cancel()
                // 缺少依赖库的版本启动时必然崩溃，不应出现在版本列表中
                json.delete()
                error("有 ${result.failures.size} 个文件下载失败，请重试。\n" + result.failures.take(3).joinToString("\n"))
            }
            if (apiJob != null) {
                WclTasks.step(STEP_FABRIC_API)
                apiJob.await().getOrElse { error("版本已安装完成，但 Fabric API 下载失败：${it.message}。可前往「Mod」页补充下载。") }
            }
        }
    }

    /** 安装一个版本所经历的步骤，供下载列表显示。 */
    fun steps(loader: LoaderKind?, fabricApi: Boolean): List<WclTasks.Step> = when (loader) {
        null -> WclInstallSteps.vanilla
        LoaderKind.Fabric -> WclInstallSteps.vanilla + listOfNotNull(
            WclTasks.Step(WclInstallSteps.LOADER_LIBRARIES, 8),
            WclTasks.Step(STEP_FABRIC_API, 2).takeIf { fabricApi },
        )
        LoaderKind.OptiFine ->
            listOf(WclTasks.Step(WclOptiFineInstaller.STEP_DOWNLOAD, 5)) + WclInstallSteps.vanilla +
                WclTasks.Step(WclOptiFineInstaller.STEP_PATCH, 10) + WclTasks.Step(STEP_FINISH, 3)
        LoaderKind.Forge, LoaderKind.NeoForge ->
            listOf(WclTasks.Step(STEP_INSTALLER, 3)) + WclInstallSteps.vanilla +
                WclTasks.Step(WclInstallSteps.LOADER_LIBRARIES, 10) + WclTasks.Step(STEP_RUN_INSTALLER, 15) +
                WclTasks.Step(STEP_FINISH, 4)
    }

    private const val STEP_INSTALLER = "下载加载器安装器"
    private const val STEP_RUN_INSTALLER = "运行加载器安装器"
    private const val STEP_FABRIC_API = "下载 Fabric API"
    const val STEP_FINISH = "整理版本文件"

    /**
     * Forge / NeoForge：安装原版 → 运行官方安装器生成补丁后的游戏文件 → 将生成的版本重命名为 [name]。
     */
    private suspend fun installForge(
        context: Context,
        core: LauncherCore,
        layout: PathLayout,
        gameVersion: String,
        name: String,
        loader: LoaderChoice,
        onProgress: (String) -> Unit,
    ) {
        val installer = core.gameInstaller()
        val tracker = WclInstallSteps()
        val progress: (GameInstaller.InstallProgress) -> Unit = {
            tracker.onInstall(it)
            onProgress(WclOfficialInstall.formatProgress(it))
        }

        onProgress("正在下载 ${loader.kind.name} 安装器…")
        WclTasks.step(STEP_INSTALLER)
        val jar = File(context.cacheDir, "loader-installer.jar")
        jar.delete()
        val url = if (loader.kind == LoaderKind.NeoForge) {
            ForgeMeta.neoForgeInstallerUrl(loader.version)
        } else {
            ForgeMeta.forgeInstallerUrl(gameVersion, loader.version)
        }
        val downloaded = core.downloader.download(
            DownloadRequest(url = core.activeEndpoints.rewriteDownloadUrl(url), destPath = jar.absolutePath),
            WclInstallSteps.file(STEP_INSTALLER),
        )
        if (downloaded is DownloadResult.Failed) error("安装器下载失败：${downloaded.message}")

        val (profile, versionText) = ZipFile(jar).use { zip ->
            fun read(entry: String) = zip.getEntry(entry)?.let { zip.getInputStream(it).bufferedReader().readText() }
            read("install_profile.json") to read("version.json")
        }
        if (profile == null || versionText == null) error("该版本的安装器过旧，暂不支持。")
        val builtId = VersionJson.parse(versionText).id

        onProgress("正在安装原版 $gameVersion…")
        val vanilla = installer.install(gameVersion, layout, progress)
        if (vanilla.failures.isNotEmpty()) error("原版有 ${vanilla.failures.size} 个文件下载失败，请重试。")

        onProgress("正在下载加载器依赖库…")
        val missing = installer.downloadLibraries(
            VersionJson.libraries(profile) + VersionJson.libraries(versionText),
            layout,
            progress,
        )
        if (missing.isNotEmpty()) error("有 ${missing.size} 个依赖库下载失败，请重试。\n" + missing.take(3).joinToString("\n"))

        val java = when (val r = WclJreInstaller.ensureJava(context, gameVersion, null)) {
            is WclJreInstaller.Result.Ok -> r.javaHome
            is WclJreInstaller.Result.Err -> error(r.message)
        }
        withoutOutputChecks(jar, profile)
        // 安装器要求目录中存在官方启动器的配置文件
        val profiles = File(layout.gameDir, "launcher_profiles.json")
        if (!profiles.isFile) profiles.writeText("""{"profiles":{}}""")

        val builtDir = File(layout.versionDir(builtId))
        val builtExisted = builtDir.exists()
        val log = File(layout.logDir, "installer.log")
        WclTasks.step(STEP_RUN_INSTALLER)
        val command = if (loader.kind == LoaderKind.NeoForge) "--install-client" else "--installClient"
        WclInstallerService.run(
            context,
            java,
            listOf("-Xmx1G", "-jar", jar.absolutePath, command, layout.gameDir),
            File(layout.gameDir),
            log,
        ) {
            val last = runCatching { log.readLines().lastOrNull { it.isNotBlank() } }.getOrNull()
            onProgress("正在运行安装器，可能需要几分钟…\n" + last.orEmpty().trim().takeLast(80))
        }
        val output = runCatching { log.readText() }.getOrDefault("")
        if ("Successfully installed client" !in output) {
            // 安装器在失败前已写入版本 json，保留会使其成为无法启动的版本
            if (!builtExisted) builtDir.deleteRecursively()
            val tail = output.lines().filter { it.isNotBlank() }.takeLast(4).joinToString("\n")
            error("安装器未能成功完成。\n$tail\n完整日志：${log.path}")
        }
        jar.delete()

        onProgress("正在整理版本…")
        if (name != builtId && !builtExisted) builtDir.deleteRecursively()
        WclTasks.step(STEP_FINISH)
        val result = installer.installFromJson(name, VersionJson.rename(versionText, name, gameVersion), layout) {
            onProgress(WclOfficialInstall.formatProgress(it))
        }
        if (result.failures.isNotEmpty()) {
            File(layout.versionJson(name)).delete()
            error("有 ${result.failures.size} 个文件下载失败，请重试。\n" + result.failures.take(3).joinToString("\n"))
        }
    }

    /**
     * 处理器会比对生成 jar 的哈希，而 Android 的压缩库与桌面版压缩出的字节不同，即使内容一致也会判定失败。
     * 移除 `outputs` 后安装器不再比对；输入的库在下载时已按 SHA1 校验。
     */
    private fun withoutOutputChecks(jar: File, profile: String) {
        val json = JSONObject(profile)
        val processors = json.optJSONArray("processors") ?: return
        var changed = false
        for (i in 0 until processors.length()) {
            if (processors.getJSONObject(i).remove("outputs") != null) changed = true
        }
        if (!changed) return
        val patched = File(jar.path + ".patched")
        ZipFile(jar).use { source ->
            ZipOutputStream(patched.outputStream().buffered()).use { out ->
                for (entry in source.entries()) {
                    // 内容修改后原签名不再有效，同时移除签名文件
                    if (entry.name.startsWith("META-INF/") && entry.name.substringAfterLast('.') in SIGNATURE_FILES) continue
                    out.putNextEntry(ZipEntry(entry.name))
                    if (entry.name == "install_profile.json") {
                        out.write(json.toString().toByteArray())
                    } else {
                        source.getInputStream(entry).use { it.copyTo(out) }
                    }
                    out.closeEntry()
                }
            }
        }
        check(patched.renameTo(jar)) { "无法改写安装器" }
    }

    private val SIGNATURE_FILES = setOf("SF", "RSA", "DSA")

    private fun core(context: Context) = run {
        WclCoreBridge.ensure(context)
        if (WclCoreBridge.usingFixture) WclCoreBridge.switchMode(context, useFixture = false)
        WclCoreBridge.coreOrNull() ?: error("启动器核心未就绪")
    }
}
