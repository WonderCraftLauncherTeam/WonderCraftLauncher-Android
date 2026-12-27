package com.WCL.launcher.core.install

import com.WCL.launcher.core.download.Checksum
import com.WCL.launcher.core.download.DownloadRequest
import com.WCL.launcher.core.download.DownloadResult
import com.WCL.launcher.core.download.Downloader
import com.WCL.launcher.core.download.HashAlgo
import com.WCL.launcher.core.download.ProgressCallback
import com.WCL.launcher.core.path.PathLayout
import com.WCL.launcher.core.version.LibraryMeta
import com.WCL.launcher.core.version.LibraryRules
import com.WCL.launcher.core.version.ManifestEndpoints
import com.WCL.launcher.core.version.ParsedVersion
import com.WCL.launcher.core.version.VersionCatalog
import com.WCL.launcher.core.version.VersionJson
import com.WCL.launcher.core.version.mavenPathFromName
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okio.FileSystem
import okio.Path
import okio.Path.Companion.toPath

/**
 * 根据版本 JSON 安装 client / libraries / asset index（及 objects）。
 *
 * 自主实现，遵循 Mojang 公开协议。对 PCL2 仅可在注释中借鉴产品思路（安装进度），不得复制其代码。
 * natives 分类库会下载并解压到 [PathLayout.nativesDir]（见 [InstallResult.nativesDir]）。
 *
 * 失败语义：
 * - 清单 / version json 无法获取或解析失败 → [IllegalArgumentException]，消息中包含 version id
 * - client jar 最终不存在或校验失败 → 抛出异常并终止，不会仅写入 [InstallResult.failures] 后视为成功
 * - 目标目录不可写（创建目录 / 写入 json）→ 直接失败
 * - [ParsedVersion.inheritsFrom]：先安装父版本再安装本版本；父版本失败则本版本失败并说明原因；循环依赖直接失败
 * - 子版本没有自己的 client 时，将父版本的 client jar 复制到子目录，使已安装索引将其列为完整安装
 * - 库 / asset 单个文件失败时仍写入 [InstallResult.failures]
 * 模组加载器的 version json 不在官方清单中，请通过 [installFromJson] 传入。本类不启动 JVM，也不执行渲染。
 */
class GameInstaller(
    private val catalog: VersionCatalog,
    private val downloader: Downloader,
    private val endpoints: ManifestEndpoints = ManifestEndpoints.Official,
    private val fileSystem: FileSystem = FileSystem.SYSTEM,
    /** 目标操作系统：linux / windows / osx。安卓应用层建议传入 "linux"。 */
    private val osName: String = "linux",
    private val osArch: String = "x86_64",
    /** 是否下载完整的 asset objects（体积较大；默认 true）。 */
    private val downloadAssetObjects: Boolean = true,
) {
    data class InstallProgress(
        val phase: String,
        val completed: Int,
        val total: Int,
        val currentFile: String? = null,
        val bytesReceived: Long = 0,
        val totalBytes: Long? = null,
    )

    data class InstallResult(
        val versionId: String,
        val versionJsonPath: String,
        val clientJarPath: String,
        val libraryPaths: List<String>,
        val assetIndexPath: String?,
        val assetsDownloaded: Int,
        val nativesDownloaded: List<String>,
        /** 解压目标目录：[PathLayout.nativesDir]。 */
        val nativesDir: String,
        /** 解压写出的文件数（含覆盖；跨多个 natives jar 累计）。 */
        val nativesExtractedCount: Int,
        val failures: List<String>,
    )

    suspend fun install(
        versionId: String,
        layout: PathLayout,
        onProgress: ((InstallProgress) -> Unit)? = null,
    ): InstallResult = installInternal(versionId, layout, onProgress, ancestry = emptySet())

    /** 按调用方提供的 version json 安装（如 Fabric profile）；inheritsFrom 指向的父版本仍从清单安装。 */
    suspend fun installFromJson(
        versionId: String,
        versionText: String,
        layout: PathLayout,
        onProgress: ((InstallProgress) -> Unit)? = null,
    ): InstallResult = installInternal(versionId, layout, onProgress, emptySet(), versionText)

    /** 预先下载 Forge 安装器所需的库（使用镜像并提供进度），返回失败列表。 */
    suspend fun downloadLibraries(
        libraries: List<LibraryMeta>,
        layout: PathLayout,
        onProgress: ((InstallProgress) -> Unit)? = null,
    ): List<String> {
        val tasks = libraries.mapNotNull { lib ->
            val art = lib.artifact ?: return@mapNotNull null
            val url = art.url?.takeIf { it.isNotEmpty() } ?: return@mapNotNull null
            DownloadRequest(
                url = endpoints.rewriteDownloadUrl(url),
                destPath = layout.libraryFile(art.path ?: mavenPathFromName(lib.name)),
                checksum = art.sha1?.let { Checksum(HashAlgo.SHA1, it) },
            )
        }
        val failures = mutableListOf<String>()
        downloadSoft(tasks, phase = "download", onProgress, failures)
        return failures
    }

    private suspend fun installInternal(
        versionId: String,
        layout: PathLayout,
        onProgress: ((InstallProgress) -> Unit)?,
        ancestry: Set<String>,
        providedText: String? = null,
    ): InstallResult {
        if (versionId in ancestry) {
            val chain = (ancestry + versionId).joinToString(" -> ")
            throw IllegalArgumentException(
                "circular inheritsFrom involving $versionId (chain: $chain)",
            )
        }

        val versionText = providedText ?: fetchVersionJsonOrThrow(versionId)
        val parsed = parseVersionJsonOrThrow(versionId, versionText)

        val parentId = parsed.inheritsFrom?.trim()?.takeIf { it.isNotEmpty() }
        var parentResult: InstallResult? = null
        if (parentId != null) {
            try {
                parentResult = installInternal(parentId, layout, onProgress, ancestry + versionId)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                throw IllegalArgumentException(
                    "failed to install parent version $parentId for $versionId: ${e.message}",
                    e,
                )
            }
        }

        val versionJsonPath = layout.versionJson(versionId)
        // 先写入“安装中”标记，待所有文件下载完成且无失败后再删除。中途被中断时标记仍然存在，
        // 该版本不会被视为已安装，避免到启动时才发现缺少文件。
        markInstalling(versionId, layout)
        writeVersionJsonOrThrow(versionId, layout, versionJsonPath, versionText)

        val clientPath = layout.clientJar(versionId)
        resolveClientJar(versionId, parentId, parsed, layout, clientPath, onProgress)

        val libraryPaths = mutableListOf<String>()
        val nativesPaths = mutableListOf<String>()
        val tasks = mutableListOf<DownloadRequest>()
        collectLibraryTasks(parsed, layout, libraryPaths, nativesPaths, tasks)

        var assetIndexPath: String? = null
        parsed.assetIndex?.let { ai ->
            val idxPath = layout.assetIndexFile(ai.id)
            assetIndexPath = idxPath
            val idxUrl = ai.url
                ?: throw IllegalArgumentException("assetIndex.url missing for $versionId")
            tasks += DownloadRequest(
                url = endpoints.rewriteDownloadUrl(idxUrl),
                destPath = idxPath,
                checksum = ai.sha1?.let { Checksum(HashAlgo.SHA1, it) },
            )
        }

        val failures = mutableListOf<String>()
        // 父版本自身的库与资源失败不可被忽略
        parentResult?.failures?.forEach { failures += "parent $parentId: $it" }
        downloadSoft(tasks, phase = "download", onProgress, failures)

        var assetsDownloaded = 0
        val idx = assetIndexPath
        if (downloadAssetObjects && idx != null && fileSystem.exists(idx.toPath())) {
            assetsDownloaded = downloadAssetObjects(layout, idx, onProgress, failures)
        }

        val nativesDirPath = layout.nativesDir(versionId)
        var nativesExtractedCount = 0
        // 子版本（Fabric/Forge 等）没有自己的 natives 时需使用父版本的，因此一并解压到子版本的 natives 目录
        val allNatives = (parentResult?.nativesDownloaded.orEmpty() + nativesPaths).distinct()
        val existingNatives = allNatives.filter { fileSystem.exists(it.toPath()) }
        if (existingNatives.isNotEmpty()) {
            onProgress?.invoke(InstallProgress("natives", 0, existingNatives.size))
            try {
                nativesExtractedCount = NativesExtractor.extractAll(existingNatives, nativesDirPath)
            } catch (e: Exception) {
                failures += "natives extract: ${e.message}"
            }
            onProgress?.invoke(InstallProgress("natives", existingNatives.size, existingNatives.size))
        }

        ensureClientJarPresent(versionId, clientPath)
        if (!isRegularFile(versionJsonPath.toPath())) {
            throw IllegalStateException(
                "version json missing after install: $versionId at $versionJsonPath",
            )
        }

        if (failures.isEmpty()) clearInstalling(versionId, layout)
        onProgress?.invoke(InstallProgress("done", 1, 1))
        return InstallResult(
            versionId = versionId,
            versionJsonPath = versionJsonPath,
            clientJarPath = clientPath,
            libraryPaths = libraryPaths,
            assetIndexPath = assetIndexPath,
            assetsDownloaded = assetsDownloaded,
            nativesDownloaded = allNatives,
            nativesDir = nativesDirPath,
            nativesExtractedCount = nativesExtractedCount,
            failures = failures,
        )
    }

    private fun markInstalling(versionId: String, layout: PathLayout) {
        runCatching {
            val dir = layout.versionDir(versionId).toPath()
            if (!fileSystem.exists(dir)) fileSystem.createDirectories(dir)
            fileSystem.write(installingMarker(versionId, layout)) { writeUtf8("installing") }
        }
    }

    private fun clearInstalling(versionId: String, layout: PathLayout) {
        runCatching { fileSystem.delete(installingMarker(versionId, layout), mustExist = false) }
    }

    private fun installingMarker(versionId: String, layout: PathLayout): Path =
        "${layout.versionDir(versionId)}/$INSTALLING_MARKER".toPath()

    private suspend fun fetchVersionJsonOrThrow(versionId: String): String {
        val text = try {
            catalog.fetchVersionJson(versionId)
        } catch (e: CancellationException) {
            throw e
        } catch (e: IllegalArgumentException) {
            if (e.message.orEmpty().contains(versionId)) throw e
            throw IllegalArgumentException("version json missing: $versionId (${e.message})", e)
        } catch (e: Exception) {
            throw IllegalArgumentException("version json missing: $versionId (${e.message})", e)
        }
        return text ?: throw IllegalArgumentException("version json missing: $versionId")
    }

    private fun parseVersionJsonOrThrow(versionId: String, versionText: String): ParsedVersion {
        return try {
            VersionJson.parse(versionText)
        } catch (e: Exception) {
            throw IllegalArgumentException(
                "failed to parse version json for $versionId: ${e.message}",
                e,
            )
        }
    }

    private fun writeVersionJsonOrThrow(
        versionId: String,
        layout: PathLayout,
        versionJsonPath: String,
        versionText: String,
    ) {
        val vDir = layout.versionDir(versionId).toPath()
        try {
            val meta = fileSystem.metadataOrNull(vDir)
            if (meta == null) {
                fileSystem.createDirectories(vDir)
            } else if (!meta.isDirectory) {
                error("version directory is not a directory: $vDir")
            }
            versionJsonPath.toPath().parent?.let { parent ->
                if (!fileSystem.exists(parent)) fileSystem.createDirectories(parent)
            }
            // 先写入临时文件再重命名：写入中途被中断不会留下残缺的 json
            val target = versionJsonPath.toPath()
            val tmp = "$versionJsonPath.part".toPath()
            fileSystem.write(tmp) { writeUtf8(versionText) }
            fileSystem.atomicMove(tmp, target)
        } catch (e: Exception) {
            throw IllegalStateException(
                "cannot write version json for $versionId at $versionJsonPath: ${e.message}",
                e,
            )
        }
    }

    private suspend fun resolveClientJar(
        versionId: String,
        parentId: String?,
        parsed: ParsedVersion,
        layout: PathLayout,
        clientPath: String,
        onProgress: ((InstallProgress) -> Unit)?,
    ) {
        val client = parsed.client
        if (client != null) {
            val clientUrl = client.url
                ?: throw IllegalArgumentException("client.url missing for $versionId")
            val checksum = client.sha1?.let { Checksum(HashAlgo.SHA1, it) }
            val request = DownloadRequest(
                url = endpoints.rewriteDownloadUrl(clientUrl),
                destPath = clientPath,
                checksum = checksum,
            )
            onProgress?.invoke(InstallProgress("download", 0, 1, clientPath))
            when (
                val r = downloader.download(
                    request,
                    ProgressCallback { p ->
                        onProgress?.invoke(
                            InstallProgress(
                                "download",
                                0,
                                1,
                                clientPath,
                                p.bytesReceived,
                                p.totalBytes,
                            ),
                        )
                    },
                )
            ) {
                is DownloadResult.Success -> Unit
                is DownloadResult.Failed -> throw IllegalStateException(
                    "client jar failed for $versionId at $clientPath: ${r.message}",
                    r.cause,
                )
            }
            ensureClientJarPresent(versionId, clientPath)
            if (checksum != null && !downloader.verify(clientPath, checksum)) {
                throw IllegalStateException(
                    "client jar checksum failed for $versionId at $clientPath",
                )
            }
            return
        }
        if (parentId != null) {
            val parentJar = layout.clientJar(parentId)
            if (!isRegularFile(parentJar.toPath())) {
                throw IllegalStateException(
                    "parent client jar missing for $versionId (parent $parentId at $parentJar)",
                )
            }
            try {
                copyFile(parentJar, clientPath)
            } catch (e: Exception) {
                throw IllegalStateException(
                    "failed to copy parent client jar from $parentId to $versionId: ${e.message}",
                    e,
                )
            }
            ensureClientJarPresent(versionId, clientPath)
            return
        }
        throw IllegalArgumentException("version $versionId missing client download")
    }

    private fun collectLibraryTasks(
        parsed: ParsedVersion,
        layout: PathLayout,
        libraryPaths: MutableList<String>,
        nativesPaths: MutableList<String>,
        tasks: MutableList<DownloadRequest>,
    ) {
        for (lib in parsed.libraries) {
            if (!LibraryRules.allows(lib.rules, osName, osArch)) continue
            lib.artifact?.let { art ->
                // url 为空字符串的库由 Forge 安装器在本地生成，仅加入类路径，不下载
                if (art.url?.isEmpty() == true) {
                    libraryPaths += layout.libraryFile(art.path ?: mavenPathFromName(lib.name))
                    return@let
                }
                val path = art.path ?: mavenPathFromName(lib.name)
                val dest = layout.libraryFile(path)
                val url = art.url ?: defaultMavenUrl(path)
                libraryPaths += dest
                tasks += DownloadRequest(
                    url = endpoints.rewriteDownloadUrl(url),
                    destPath = dest,
                    checksum = art.sha1?.let { Checksum(HashAlgo.SHA1, it) },
                )
            }
            val nativeKey = lib.natives[osName] ?: continue
            val resolvedKey = nativeKey.replace("\${arch}", archToken(osArch))
            val classifier = lib.classifiers[resolvedKey] ?: lib.classifiers[nativeKey]
            if (classifier != null) {
                val path = classifier.path ?: continue
                val dest = layout.libraryFile(path)
                val url = classifier.url ?: defaultMavenUrl(path)
                nativesPaths += dest
                tasks += DownloadRequest(
                    url = endpoints.rewriteDownloadUrl(url),
                    destPath = dest,
                    checksum = classifier.sha1?.let { Checksum(HashAlgo.SHA1, it) },
                )
            }
        }
    }

    /** 限制并发数的下载；单个文件失败时记入 [failures]，不影响其他文件。 */
    private suspend fun downloadSoft(
        tasks: List<DownloadRequest>,
        phase: String,
        onProgress: ((InstallProgress) -> Unit)?,
        failures: MutableList<String>,
        failurePrefix: String = "",
    ): Int = coroutineScope {
        // 多个条目可能指向同一个文件（资源对象按内容哈希存放），并发写入同一路径会相互破坏
        val unique = tasks.distinctBy { it.destPath }
        val total = unique.size
        // 进度在同一个协程内统一计数和回调，界面层无需自行处理并发；null 表示又完成了一个文件
        val events = Channel<InstallProgress?>(Channel.UNLIMITED)
        val reporter = launch {
            var done = 0
            var last: InstallProgress? = null
            for (event in events) {
                if (event == null) done++ else last = event
                last?.let { onProgress?.invoke(it.copy(completed = done)) }
            }
        }
        val permits = Semaphore(MAX_PARALLEL_DOWNLOADS)
        val results = unique.map { req ->
            // 调用方多使用 runBlocking，若不切换调度器，写盘与校验会集中在同一个线程上
            async(Dispatchers.Default) {
                permits.withPermit {
                    events.trySend(InstallProgress(phase, 0, total, req.destPath))
                    val result = downloader.download(
                        req,
                        ProgressCallback { p ->
                            events.trySend(
                                InstallProgress(phase, 0, total, req.destPath, p.bytesReceived, p.totalBytes),
                            )
                        },
                    )
                    events.trySend(null)
                    req to result
                }
            }
        }.awaitAll()
        events.close()
        reporter.join()

        var succeeded = 0
        for ((req, result) in results) {
            when (result) {
                is DownloadResult.Success -> succeeded++
                is DownloadResult.Failed -> failures += "$failurePrefix${req.destPath}: ${result.message}"
            }
        }
        succeeded
    }

    private suspend fun downloadAssetObjects(
        layout: PathLayout,
        indexPath: String,
        onProgress: ((InstallProgress) -> Unit)?,
        failures: MutableList<String>,
    ): Int {
        val indexText = fileSystem.read(indexPath.toPath()) { readUtf8() }
        val objects = VersionJson.json.parseToJsonElement(indexText).jsonObject["objects"]?.jsonObject
            ?: return 0
        val objectTasks = objects.entries.mapNotNull { (_, v) ->
            val o = v.jsonObject
            val hash = o["hash"]?.jsonPrimitive?.content ?: return@mapNotNull null
            DownloadRequest(
                url = endpoints.rewriteDownloadUrl(
                    "https://resources.download.minecraft.net/${hash.take(2)}/$hash",
                ),
                destPath = layout.assetObjectFile(hash),
                checksum = Checksum(HashAlgo.SHA1, hash),
            )
        }
        return downloadSoft(
            objectTasks,
            phase = "assets",
            onProgress,
            failures,
            failurePrefix = "asset ",
        )
    }

    private fun ensureClientJarPresent(versionId: String, clientPath: String) {
        if (!isRegularFile(clientPath.toPath())) {
            throw IllegalStateException(
                "client jar missing after install: $versionId at $clientPath",
            )
        }
    }

    private fun copyFile(source: String, dest: String) {
        val src = source.toPath()
        val dst = dest.toPath()
        dst.parent?.let { parent ->
            if (!fileSystem.exists(parent)) fileSystem.createDirectories(parent)
        }
        fileSystem.copy(src, dst)
    }

    private fun isRegularFile(path: Path): Boolean {
        val meta = fileSystem.metadataOrNull(path) ?: return false
        return !meta.isDirectory
    }

    private fun defaultMavenUrl(path: String): String =
        "https://libraries.minecraft.net/$path"

    private fun archToken(osArch: String): String =
        if (osArch.contains("64")) "64" else "32"
}

private const val MAX_PARALLEL_DOWNLOADS = 32

/** 版本目录中的标记文件：存在即表示安装未完成。 */
const val INSTALLING_MARKER = ".wcl-installing"

typealias VersionInstaller = GameInstaller
