package com.WCLTeam.WonderCraftLauncher.ui.wireframe

import android.content.Context
import com.WCL.launcher.core.download.Checksum
import com.WCL.launcher.core.download.DownloadRequest
import com.WCL.launcher.core.download.DownloadResult
import com.WCL.launcher.core.download.HashAlgo
import com.WCL.launcher.core.modpack.Mrpack
import com.WCL.launcher.core.mods.ModFile
import com.WCLTeam.WonderCraftLauncher.util.WclInstallSteps
import com.WCLTeam.WonderCraftLauncher.util.WclLaunchAssembler
import com.WCLTeam.WonderCraftLauncher.util.WclTasks
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import java.io.File
import java.util.concurrent.atomic.AtomicInteger
import java.util.zip.ZipFile

/** 将 Modrinth 整合包安装为一个独立版本。该方法会阻塞，只能在 IO 线程调用。 */
object WclModpackBridge {
    private const val PARALLEL = 24

    /** 移除版本名中不允许出现的字符。 */
    fun versionName(title: String): String =
        title.filterNot { it in "/\\:*?\"<>|" }.trim().trim('.').ifEmpty { "整合包" }.take(60)

    /** 安装完成后返回需要提示用户的信息；没有则为 null。 */
    fun install(context: Context, file: ModFile, name: String, onProgress: (String) -> Unit): String? {
        WclCoreBridge.ensure(context)
        val core = WclCoreBridge.coreOrNull() ?: error("启动器核心未就绪")
        val layout = WclCoreBridge.layoutOrNull() ?: error("数据目录未就绪")
        val archive = File(context.cacheDir, "modpack.mrpack")
        archive.delete()
        var warning: String? = null
        onProgress("正在下载整合包…")
        WclTasks.plan(listOf(WclTasks.Step(STEP_ARCHIVE, 5), WclTasks.Step(STEP_GAME, 140)))
        WclTasks.step(STEP_ARCHIVE)
        val result = runBlocking {
            core.downloader.download(
                DownloadRequest(file.url, archive.absolutePath, file.sha1?.let { Checksum(HashAlgo.SHA1, it) }),
                WclInstallSteps.file(STEP_ARCHIVE),
            )
        }
        if (result is DownloadResult.Failed) error("整合包下载失败：${result.message}")

        ZipFile(archive).use { zip ->
            val index = zip.getEntry(Mrpack.INDEX) ?: error("整合包中缺少 ${Mrpack.INDEX}")
            val pack = Mrpack.parse(zip.getInputStream(index).bufferedReader().readText())
            val loader = pack.loader?.let { id ->
                val kind = LoaderKind.entries.firstOrNull { it.name.equals(id, ignoreCase = true) }
                    ?: error("该整合包需要 $id，启动器暂不支持。")
                LoaderChoice(kind, pack.loaderVersion ?: error("整合包未指定加载器版本"))
            }
            val dir = File(layout.versionDir(name))
            check(!dir.exists() || dir.list().isNullOrEmpty()) { "名为“$name”的版本或文件夹已存在，请更换名称。" }
            WclTasks.plan(
                listOf(WclTasks.Step(STEP_ARCHIVE, 5)) + WclInstallerBridge.steps(loader?.kind, false) +
                    WclTasks.Step(STEP_FILES, 40) + WclTasks.Step(STEP_UNZIP, 3),
            )
            try {
                WclInstallerBridge.install(context, pack.gameVersion, name, loader, null, onProgress, plan = false)
                // 整合包文件统一放在版本自身的目录中，启动时也从该目录读取
                dir.mkdirs()
                File(dir, WclLaunchAssembler.ISOLATED_MARKER).writeText("")
                val reserved = setOf("$name.json", "$name.jar").map { it.lowercase() }.toSet()

                val done = AtomicInteger()
                WclTasks.step(STEP_FILES, 0f, pack.files.size)
                runBlocking {
                    val limit = Semaphore(PARALLEL)
                    coroutineScope {
                        pack.files.filterNot { it.path.lowercase() in reserved }.map { item ->
                            async {
                                limit.withPermit {
                                    val target = File(dir, item.path)
                                    target.parentFile?.mkdirs()
                                    val got = core.downloader.download(
                                        DownloadRequest(item.url, target.absolutePath, Checksum(HashAlgo.SHA1, item.sha1)),
                                    )
                                    if (got is DownloadResult.Failed) error("${item.path} 下载失败：${got.message}")
                                    val count = done.incrementAndGet()
                                    WclTasks.step(STEP_FILES, count.toFloat() / pack.files.size, pack.files.size - count)
                                    onProgress("下载整合包文件 $count/${pack.files.size}")
                                }
                            }
                        }.awaitAll()
                    }
                }

                onProgress("正在解压配置文件…")
                WclTasks.step(STEP_UNZIP)
                for (prefix in Mrpack.OVERRIDES) {
                    for (entry in zip.entries()) {
                        if (entry.isDirectory || !entry.name.startsWith(prefix)) continue
                        val relative = entry.name.removePrefix(prefix)
                        require(Mrpack.isSafePath(relative)) { "整合包中包含不安全的路径：${entry.name}" }
                        if (relative.lowercase() in reserved) continue
                        val target = File(dir, relative)
                        target.parentFile?.mkdirs()
                        zip.getInputStream(entry).use { input -> target.outputStream().use { input.copyTo(it) } }
                    }
                }
            } catch (t: Throwable) {
                // 安装未完成的整合包无法进入游戏，整体删除
                dir.deleteRecursively()
                throw t
            }
            if (pack.files.any { SODIUM.containsMatchIn(it.path) }) {
                warning = "注意：该整合包包含 Sodium（钠），而 Sodium 不支持手机启动器，直接启动会导致崩溃。"
            }
        }
        archive.delete()
        return warning
    }

    private const val STEP_ARCHIVE = "下载整合包"
    private const val STEP_GAME = "安装游戏"
    private const val STEP_FILES = "下载整合包文件"
    private const val STEP_UNZIP = "解压配置文件"

    private val SODIUM = Regex("(?i)^mods/sodium-(fabric|neoforge)[^/]*\\.jar$")
}
