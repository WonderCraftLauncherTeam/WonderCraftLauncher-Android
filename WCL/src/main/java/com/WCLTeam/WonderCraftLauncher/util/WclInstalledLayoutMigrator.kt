package com.WCLTeam.WonderCraftLauncher.util

import com.WCL.launcher.core.path.PathLayout
import com.WCL.launcher.core.version.InstalledVersionIndex
import com.WCL.launcher.core.version.VersionJson
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okio.FileSystem
import okio.Path
import okio.Path.Companion.toPath

/**
 * 旧落点（DefaultPathLayout：versions 位于 root 下，gameDir=<root>/game）
 * → 安卓现网落点（WclAndroidPathLayout：versions 位于 <root>/.minecraft 下）的纯迁移工具。
 *
 * 不依赖 Activity / Android SDK，可在 JVM 上使用任意 [FileSystem] 与 [PathLayout] 单独测试。
 * 策略：优先复制；确认新落点 json+jar 齐全后才视为成功；不覆盖新落点中已有的同 id 完整安装；
 * 成功后不清理旧文件，便于回退。
 */
class WclInstalledLayoutMigrator(
    private val fileSystem: FileSystem = FileSystem.SYSTEM,
) {
    private val index = InstalledVersionIndex(fileSystem)

    fun listComplete(layout: PathLayout) = index.listInstalled(layout)

    fun inspect(versionId: String, layout: PathLayout) = index.inspect(versionId, layout)

    fun isComplete(layout: PathLayout, versionId: String): Boolean {
        val id = versionId.trim()
        if (id.isEmpty()) return false
        return isRegularFile(layout.versionJson(id).toPath()) &&
            isRegularFile(layout.clientJar(id).toPath())
    }

    fun listVersionDirIds(layout: PathLayout): List<String> {
        val versionsPath = layout.versions.toPath()
        val meta = fileSystem.metadataOrNull(versionsPath)
        if (meta == null || !meta.isDirectory) return emptyList()
        return fileSystem.list(versionsPath)
            .filter { fileSystem.metadataOrNull(it)?.isDirectory == true }
            .map { it.name }
            .sorted()
    }

    /**
     * 扫描旧落点中形似已安装、但无法作为新布局可启动项的目录（缺少 json 或 jar）。
     */
    fun listIncompleteLegacyIds(oldLayout: PathLayout): List<String> {
        return listVersionDirIds(oldLayout).filter { id ->
            val json = isRegularFile(oldLayout.versionJson(id).toPath())
            val jar = isRegularFile(oldLayout.clientJar(id).toPath())
            (json || jar) && !(json && jar)
        }
    }

    fun migrateAll(oldLayout: PathLayout, newLayout: PathLayout): BatchResult {
        val migrated = mutableListOf<Outcome.Migrated>()
        val already = mutableListOf<Outcome.AlreadyOnNew>()
        val failures = mutableListOf<Outcome.Failed>()
        val seen = LinkedHashSet<String>()

        for (id in listVersionDirIds(oldLayout)) {
            if (!seen.add(id)) continue
            when (val outcome = migrateVersion(id, oldLayout, newLayout)) {
                is Outcome.Migrated -> migrated += outcome
                is Outcome.AlreadyOnNew -> already += outcome
                is Outcome.Failed -> failures += outcome
                is Outcome.Skipped -> Unit
            }
        }
        return BatchResult(
            migrated = migrated,
            alreadyOnNew = already,
            failures = failures,
        )
    }

    /**
     * 将单个版本从旧布局迁移到新布局。
     * 若 json 声明了 inheritsFrom，且旧落点有完整父版本，会先尝试迁移父版本。
     */
    fun migrateVersion(
        versionId: String,
        oldLayout: PathLayout,
        newLayout: PathLayout,
    ): Outcome {
        val id = versionId.trim()
        if (id.isEmpty()) {
            return Outcome.Failed(
                versionId = versionId,
                userMessage = WclInstallMessages.migrateFailed(versionId, "版本 ID 为空"),
                reason = "empty-id",
            )
        }

        if (isComplete(newLayout, id)) {
            val deps = copyMissingDependencies(id, oldLayout, newLayout)
            copyMissingNatives(id, oldLayout, newLayout)
            return Outcome.AlreadyOnNew(
                versionId = id,
                librariesCopied = deps.librariesCopied,
                assetsCopied = deps.assetsCopied,
                assetIndexCopied = deps.assetIndexCopied,
                jsonParsed = deps.jsonParsed,
            )
        }

        val oldJson = isRegularFile(oldLayout.versionJson(id).toPath())
        val oldJar = isRegularFile(oldLayout.clientJar(id).toPath())
        if (!oldJson && !oldJar) {
            return Outcome.Skipped(id, "old-absent")
        }
        if (!oldJson || !oldJar) {
            return Outcome.Failed(
                versionId = id,
                userMessage = WclInstallMessages.migrateIncomplete(id),
                reason = "old-incomplete json=$oldJson jar=$oldJar",
            )
        }

        migrateParentIfNeeded(id, oldLayout, newLayout)

        return try {
            copyFileNoOverwrite(
                oldLayout.versionJson(id).toPath(),
                newLayout.versionJson(id).toPath(),
            )
            copyFileNoOverwrite(
                oldLayout.clientJar(id).toPath(),
                newLayout.clientJar(id).toPath(),
            )
            if (!isComplete(newLayout, id)) {
                Outcome.Failed(
                    versionId = id,
                    userMessage = WclInstallMessages.migrateFailed(id, "复制后版本清单或游戏文件仍不完整"),
                    reason = "copy-incomplete",
                )
            } else {
                val deps = copyMissingDependencies(id, oldLayout, newLayout)
                copyMissingNatives(id, oldLayout, newLayout)
                Outcome.Migrated(
                    versionId = id,
                    librariesCopied = deps.librariesCopied,
                    assetsCopied = deps.assetsCopied,
                    assetIndexCopied = deps.assetIndexCopied,
                    jsonParsed = deps.jsonParsed,
                )
            }
        } catch (t: Throwable) {
            Outcome.Failed(
                versionId = id,
                userMessage = WclInstallMessages.migrateFailed(id, "复制失败"),
                reason = t.message ?: t.javaClass.simpleName,
            )
        }
    }

    private fun migrateParentIfNeeded(
        versionId: String,
        oldLayout: PathLayout,
        newLayout: PathLayout,
    ) {
        val parent = readInheritsFrom(oldLayout.versionJson(versionId).toPath()) ?: return
        if (parent.isEmpty() || parent == versionId) return
        if (isComplete(newLayout, parent)) return
        if (isComplete(oldLayout, parent)) {
            migrateVersion(parent, oldLayout, newLayout)
        }
    }

    private fun readInheritsFrom(jsonPath: Path): String? {
        if (!isRegularFile(jsonPath)) return null
        return try {
            val text = fileSystem.read(jsonPath) { readUtf8() }
            VersionJson.parse(text).inheritsFrom?.trim()?.takeIf { it.isNotEmpty() }
        } catch (_: Throwable) {
            null
        }
    }

    private fun copyMissingDependencies(
        versionId: String,
        oldLayout: PathLayout,
        newLayout: PathLayout,
    ): DepsCopy {
        val jsonPath = when {
            isRegularFile(newLayout.versionJson(versionId).toPath()) ->
                newLayout.versionJson(versionId).toPath()
            isRegularFile(oldLayout.versionJson(versionId).toPath()) ->
                oldLayout.versionJson(versionId).toPath()
            else -> return DepsCopy(jsonParsed = false)
        }
        val parsed = try {
            val text = fileSystem.read(jsonPath) { readUtf8() }
            VersionJson.parse(text)
        } catch (_: Throwable) {
            return DepsCopy(jsonParsed = false)
        }

        var librariesCopied = 0
        for (lib in parsed.libraries) {
            val relatives = linkedSetOf<String>()
            val artifactPath = lib.artifact?.path?.trim()?.takeIf { it.isNotEmpty() }
                ?: runCatching { mavenPathFromName(lib.name) }.getOrNull()
            if (!artifactPath.isNullOrEmpty()) relatives += artifactPath
            lib.classifiers.values.forEach { art ->
                art.path?.trim()?.takeIf { it.isNotEmpty() }?.let { relatives += it }
            }
            for (rel in relatives) {
                val src = oldLayout.libraryFile(rel).toPath()
                val dest = newLayout.libraryFile(rel).toPath()
                if (copyFileNoOverwrite(src, dest)) librariesCopied++
            }
        }

        var assetsCopied = 0
        var assetIndexCopied = false
        val indexId = parsed.assetIndex?.id?.trim()?.takeIf { it.isNotEmpty() }
            ?: parsed.assets?.trim()?.takeIf { it.isNotEmpty() }
        if (indexId != null) {
            val oldIdx = oldLayout.assetIndexFile(indexId).toPath()
            val newIdx = newLayout.assetIndexFile(indexId).toPath()
            if (copyFileNoOverwrite(oldIdx, newIdx)) {
                assetIndexCopied = true
                assetsCopied++
            }
            val idxPath = when {
                isRegularFile(newIdx) -> newIdx
                isRegularFile(oldIdx) -> oldIdx
                else -> null
            }
            if (idxPath != null) {
                assetsCopied += copyMissingAssetObjects(idxPath, oldLayout, newLayout)
            }
        }
        return DepsCopy(
            jsonParsed = true,
            librariesCopied = librariesCopied,
            assetsCopied = assetsCopied,
            assetIndexCopied = assetIndexCopied,
        )
    }

    private fun copyMissingAssetObjects(
        indexPath: Path,
        oldLayout: PathLayout,
        newLayout: PathLayout,
    ): Int {
        val objects = try {
            val text = fileSystem.read(indexPath) { readUtf8() }
            VersionJson.json.parseToJsonElement(text).jsonObject["objects"]?.jsonObject
        } catch (_: Throwable) {
            return 0
        } ?: return 0
        var copied = 0
        for ((_, value) in objects) {
            val hash = try {
                value.jsonObject["hash"]?.jsonPrimitive?.content?.trim().orEmpty()
            } catch (_: Throwable) {
                ""
            }
            if (hash.length < 2) continue
            val src = oldLayout.assetObjectFile(hash).toPath()
            val dest = newLayout.assetObjectFile(hash).toPath()
            if (copyFileNoOverwrite(src, dest)) copied++
        }
        return copied
    }

    private fun copyMissingNatives(
        versionId: String,
        oldLayout: PathLayout,
        newLayout: PathLayout,
    ) {
        val srcDir = oldLayout.nativesDir(versionId).toPath()
        val destDir = newLayout.nativesDir(versionId).toPath()
        val meta = fileSystem.metadataOrNull(srcDir)
        if (meta == null || !meta.isDirectory) return
        copyDirNoOverwrite(srcDir, destDir)
    }

    private fun copyDirNoOverwrite(srcDir: Path, destDir: Path) {
        val meta = fileSystem.metadataOrNull(srcDir) ?: return
        if (!meta.isDirectory) return
        fileSystem.createDirectories(destDir)
        for (child in fileSystem.list(srcDir)) {
            val target = destDir / child.name
            val childMeta = fileSystem.metadataOrNull(child) ?: continue
            if (childMeta.isDirectory) {
                copyDirNoOverwrite(child, target)
            } else {
                copyFileNoOverwrite(child, target)
            }
        }
    }

    /**
     * 仅当源存在且目标不存在时复制。目标已存在则跳过（不覆盖）。
     * @return true 表示实际复制了新文件
     */
    private fun copyFileNoOverwrite(src: Path, dest: Path): Boolean {
        if (!isRegularFile(src)) return false
        if (isRegularFile(dest)) return false
        val parent = dest.parent ?: return false
        fileSystem.createDirectories(parent)
        val tmp = parent / (dest.name + ".migrating")
        if (fileSystem.exists(tmp)) {
            fileSystem.delete(tmp)
        }
        try {
            fileSystem.copy(src, tmp)
            if (isRegularFile(dest)) {
                fileSystem.delete(tmp)
                return false
            }
            fileSystem.atomicMove(tmp, dest)
            return isRegularFile(dest)
        } catch (t: Throwable) {
            runCatching { if (fileSystem.exists(tmp)) fileSystem.delete(tmp) }
            throw t
        }
    }

    private fun isRegularFile(path: Path): Boolean {
        val meta = fileSystem.metadataOrNull(path) ?: return false
        return !meta.isDirectory
    }

    private fun mavenPathFromName(name: String): String {
        val parts = name.split(":")
        require(parts.size >= 3) { "bad maven name $name" }
        val group = parts[0].replace('.', '/')
        val artifact = parts[1]
        val version = parts[2]
        val classifier = parts.getOrNull(3)
        val file = if (classifier != null) {
            "$artifact-$version-$classifier.jar"
        } else {
            "$artifact-$version.jar"
        }
        return "$group/$artifact/$version/$file"
    }

    data class DepsCopy(
        val jsonParsed: Boolean,
        val librariesCopied: Int = 0,
        val assetsCopied: Int = 0,
        val assetIndexCopied: Boolean = false,
    )

    data class BatchResult(
        val migrated: List<Outcome.Migrated> = emptyList(),
        val alreadyOnNew: List<Outcome.AlreadyOnNew> = emptyList(),
        val failures: List<Outcome.Failed> = emptyList(),
    )

    sealed class Outcome {
        abstract val versionId: String

        data class Migrated(
            override val versionId: String,
            val librariesCopied: Int,
            val assetsCopied: Int,
            val assetIndexCopied: Boolean,
            val jsonParsed: Boolean,
        ) : Outcome()

        data class AlreadyOnNew(
            override val versionId: String,
            val librariesCopied: Int,
            val assetsCopied: Int,
            val assetIndexCopied: Boolean,
            val jsonParsed: Boolean,
        ) : Outcome()

        data class Failed(
            override val versionId: String,
            val userMessage: String,
            val reason: String,
        ) : Outcome()

        data class Skipped(
            override val versionId: String,
            val reason: String,
        ) : Outcome()
    }
}

/** 面向用户的提示：不得出现 filesDir 等开发者术语。 */
object WclInstallMessages {
    const val ANDROID_EXTERNAL_ROOT = "/storage/emulated/0/WCL"
    const val ANDROID_GAME_DIR = "/storage/emulated/0/WCL/.minecraft"

    fun migrateFailed(versionId: String, detail: String? = null): String {
        val id = versionId.trim().ifEmpty { versionId }
        val base = "版本 $id 仍在应用私有目录，未能迁到 $ANDROID_GAME_DIR，无法组包。"
        val extra = detail?.trim().orEmpty()
        return if (extra.isEmpty()) base else "$base$extra。"
    }

    fun migrateIncomplete(versionId: String): String {
        val id = versionId.trim().ifEmpty { versionId }
        return "版本 $id 仍在应用私有目录且不完整（缺少版本清单或游戏文件），未能迁到 $ANDROID_GAME_DIR，无法组包。"
    }

    fun inspectFailed(versionId: String, raw: String?): String {
        val id = versionId.trim().ifEmpty { versionId }
        val text = raw.orEmpty()
        val atIdx = text.indexOf(" at ")
        val pathHint = if (atIdx >= 0) {
            val cand = text.substring(atIdx + 4).substringBefore(": ").trim().trimEnd(':')
            if (cand.contains('/') || cand.endsWith(".json", ignoreCase = true)) cand else ""
        } else {
            ""
        }
        val where = if (pathHint.isNotEmpty()) "（$pathHint）" else ""
        return "版本 $id 的版本清单无法读取或解析$where，无法组包。"
    }

    fun missingInstalled(versionId: String, jsonPath: String?): String {
        val id = versionId.trim().ifEmpty { versionId }
        val path = jsonPath?.trim().orEmpty().ifEmpty { "$ANDROID_GAME_DIR/versions/$id/$id.json" }
        return "未找到已安装版本 $id 的版本清单（$path），无法组包。"
    }

    fun installSuccess(
        versionId: String,
        gameDir: String,
        nativesExtractedCount: Int,
        downloadAssetObjects: Boolean,
        assetsDownloaded: Int,
    ): String {
        val id = versionId.trim().ifEmpty { versionId }
        val dir = gameDir.trim().ifEmpty { ANDROID_GAME_DIR }
        return buildString {
            appendLine("✅ 已安装 $id")
            appendLine("文件位置：$dir")
            appendLine("已写入版本清单、游戏主文件、依赖库和资源索引。")
            if (nativesExtractedCount > 0) {
                appendLine("已解压原生库（$nativesExtractedCount 个文件）。")
            }
            if (!downloadAssetObjects) {
                appendLine("本次未下载游戏资源对象（贴图、声音等），游戏资源尚不完整。")
            } else {
                appendLine("已下载游戏资源对象 $assetsDownloaded 个。")
            }
            appendLine("已出现在已安装列表中，返回首页即可启动。")
        }.trimEnd()
    }

    fun installNetworkOrManifestFailed(versionId: String): String {
        val id = versionId.trim().ifEmpty { versionId }
        return "安装失败：无法获取版本 $id 的清单或下载所需文件，请检查网络后重试。"
    }

    fun installStoragePermissionFailed(gameDir: String = ANDROID_GAME_DIR): String {
        val dir = gameDir.trim().ifEmpty { ANDROID_GAME_DIR }
        return "安装失败：存储权限不足，无法写入 $dir。"
    }

    fun installDiskNotWritable(gameDir: String = ANDROID_GAME_DIR): String {
        val dir = gameDir.trim().ifEmpty { ANDROID_GAME_DIR }
        return "安装失败：磁盘不可写，无法把版本文件写到 $dir。"
    }

    fun installClientMissing(versionId: String): String {
        val id = versionId.trim().ifEmpty { versionId }
        return "安装失败：版本 $id 的游戏主文件未能安装，不能算安装成功。"
    }

    fun installIncomplete(versionId: String, detail: String? = null): String {
        val id = versionId.trim().ifEmpty { versionId }
        val extra = detail?.trim().orEmpty()
        val base = "安装失败：版本 $id 的版本清单或游戏主文件不完整，不能算安装成功。"
        return if (extra.isEmpty()) base else "$base$extra。"
    }

    fun installFailuresPresent(versionId: String, failureCount: Int): String {
        val id = versionId.trim().ifEmpty { versionId }
        val n = failureCount.coerceAtLeast(1)
        return "安装失败：版本 $id 有 $n 个文件未能安装，不能算安装成功。"
    }

    fun installFailedGeneric(versionId: String): String {
        val id = versionId.trim().ifEmpty { versionId }
        return "安装失败：版本 $id 未能完成安装，请稍后重试。"
    }
}
