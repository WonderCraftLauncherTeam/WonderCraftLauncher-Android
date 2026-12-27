package com.WCLTeam.WonderCraftLauncher.ui.wireframe

import android.content.Context
import com.WCLTeam.WonderCraftLauncher.util.WclTasks
import com.WCLTeam.WonderCraftLauncher.util.WclLaunchAssembler
import com.WCLTeam.WonderCraftLauncher.util.WclPaths
import com.WCLTeam.WonderCraftLauncher.util.WclStorageAccess
import com.WCL.launcher.core.mods.ContentType
import com.WCL.launcher.core.mods.ModFile
import com.WCL.launcher.core.mods.ModSummary
import com.WCL.launcher.core.mods.ModsFolder
import com.WCL.launcher.core.path.WclAndroidPathLayoutFactory
import com.WCL.launcher.core.version.VersionJson
import java.io.File
import java.util.zip.ZipFile
import org.json.JSONObject
import kotlinx.coroutines.runBlocking

/** mods 目录中的一个 jar 文件；无法读取 [title] 时使用文件名。 */
data class InstalledMod(val file: File, val title: String, val version: String?)

/** 下载页的 Mod、资源包、光影分类（整合包的搜索也通过此处）。与当前选中的版本无关，下载目录由用户选择。方法均会阻塞，只能在 IO 线程调用。 */
object WclModBridge {

    fun search(context: Context, query: String, loader: LoaderKind, type: ContentType): List<ModSummary> =
        runBlocking { api(context).search(query, loader = loader.modrinth, type = type) }

    fun versions(context: Context, projectId: String, loader: LoaderKind, type: ContentType): List<ModFile> =
        runBlocking { api(context).versions(projectId, loader = loader.modrinth, type = type) }

    /** 当前选中版本的加载器；原版或无版本时按 Fabric 处理。 */
    fun currentLoader(context: Context): LoaderKind {
        val text = selectedVersionJson(context)?.second ?: return LoaderKind.Fabric
        return when {
            "net.fabricmc" in text -> LoaderKind.Fabric
            "neoforge" in text -> LoaderKind.NeoForge
            "net.minecraftforge" in text -> LoaderKind.Forge
            else -> LoaderKind.Fabric
        }
    }

    private val LoaderKind.modrinth get() = name.lowercase()

    private fun selectedVersionJson(context: Context): Pair<String, String>? {
        val layout = WclAndroidPathLayoutFactory().create(WclPaths.EXTERNAL_ROOT)
        WclDirectLaunch.ensureConfigBlocking(context)
        val id = WclDirectLaunch.resolveInstalledVersionId(context).orEmpty()
        return runCatching { id to File(layout.versionJson(id)).readText() }.getOrNull()
    }

    /** [versionId] 启动时读取的 mods 目录；非加载器版本返回 null。 */
    fun modsDir(context: Context, versionId: String): File? {
        val layout = WclAndroidPathLayoutFactory().create(WclPaths.EXTERNAL_ROOT)
        val parsed = runCatching { VersionJson.parse(File(layout.versionJson(versionId)).readText()) }.getOrNull()
        // 与 WclLaunchAssembler 一致：加载器版本始终隔离
        return if (parsed?.inheritsFrom != null) File(layout.versionDir(versionId), "mods") else null
    }

    fun installedMods(dir: File): List<InstalledMod> =
        dir.listFiles { f -> f.isFile && f.name.endsWith(".jar", ignoreCase = true) }
            .orEmpty()
            .map(::readMod)
            .sortedBy { it.title.lowercase() }

    private fun readMod(jar: File): InstalledMod {
        val (name, version) = runCatching {
            ZipFile(jar).use { zip ->
                fun read(entry: String) = zip.getEntry(entry)?.let { zip.getInputStream(it).bufferedReader().readText() }
                val fabric = read("fabric.mod.json")
                if (fabric != null) {
                    val json = JSONObject(fabric)
                    return@use json.optString("name") to json.optString("version")
                }
                // Forge / NeoForge：仅取第一个 [[mods]] 中的显示名和版本，足以满足列表显示
                val toml = read("META-INF/neoforge.mods.toml") ?: read("META-INF/mods.toml") ?: return@use "" to ""
                val mods = toml.substringAfter("[[mods]]")
                fun value(key: String) = Regex("(?m)^\\s*$key\\s*=\\s*\"([^\"]*)\"").find(mods)?.groupValues?.get(1).orEmpty()
                // 版本为 ${file.jarVersion} 这类占位符时不显示
                value("displayName") to value("version").takeUnless { '$' in it }.orEmpty()
            }
        }.getOrDefault("" to "")
        return InstalledMod(jar, name.ifEmpty { jar.name }, version.ifEmpty { null })
    }

    /** 选择文件夹时的起始位置：当前版本读取此类内容的目录。 */
    fun defaultFolder(context: Context, type: ContentType): File {
        val layout = WclAndroidPathLayoutFactory().create(WclPaths.EXTERNAL_ROOT)
        val id = selectedVersionJson(context)?.first
        if (type == ContentType.Mod) return id?.let { modsDir(context, it) } ?: File(layout.gameDir)
        val gameDir = id?.let { WclLaunchAssembler.gameDirOf(context, layout, it) } ?: layout.gameDir
        return File(gameDir, if (type == ContentType.Shader) "shaderpacks" else "resourcepacks")
    }

    /** 将 [file] 及其必需的前置依赖下载到 [folder]，返回下载的文件名。 */
    fun download(
        context: Context,
        file: ModFile,
        gameVersion: String,
        loader: LoaderKind,
        folder: File,
        type: ContentType,
        onProgress: (String) -> Unit,
    ): List<String> {
        check(WclStorageAccess.hasAccess(context)) { WclStorageAccess.missingAccessMessage() }
        val target = ModsFolder(folder.absolutePath)
        WclTasks.plan(
            listOfNotNull(
                WclTasks.Step(STEP_PLAN, 5).takeIf { type == ContentType.Mod },
                WclTasks.Step(STEP_FILES, 95),
            ),
        )
        return runBlocking {
            // 仅 Mod 存在需要一并下载的前置依赖
            val files = if (type == ContentType.Mod) {
                onProgress("正在查找前置依赖…")
                WclTasks.step(STEP_PLAN)
                api(context).plan(file, gameVersion, target.installed().keys, loader.modrinth)
            } else {
                listOf(file)
            }
            WclTasks.step(STEP_FILES, 0f, files.size)
            target.install(files, core(context).downloader, onProgress) { done ->
                WclTasks.step(STEP_FILES, done, files.size - (done * files.size).toInt())
            }
            files.map { it.fileName }
        }
    }

    private const val STEP_PLAN = "查找前置依赖"
    private const val STEP_FILES = "下载文件"

    private fun core(context: Context) = run {
        WclCoreBridge.ensure(context)
        WclCoreBridge.coreOrNull() ?: error("启动器核心未就绪")
    }

    private fun api(context: Context) = core(context).modrinth() ?: error("启动器核心缺少网络客户端")
}
