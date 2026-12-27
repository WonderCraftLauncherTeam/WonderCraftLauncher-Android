package com.WCL.launcher.core.version

import com.WCL.launcher.core.path.PathLayout
import okio.FileSystem
import okio.Path
import okio.Path.Companion.toPath

/**
 * 已安装版本的基础信息。
 *
 * 已安装的判定由调用方传入的 [com.WCL.launcher.core.path.PathLayout] 决定路径，
 * 核心不硬编码 filesDir 或任何安卓绝对路径。
 */
data class InstalledVersionInfo(
    val id: String,
    val jsonPresent: Boolean,
    val jarPresent: Boolean,
    /**
     * 从 version json 读取的游戏版本：依次取 inheritsFrom、clientVersion、id。
     * json 缺失或不可读时为 null，不作推测。
     */
    val gameVersion: String? = null,
    val type: VersionType? = null,
    /** 非空表示该版本叠加在另一个版本之上（加载器版本）。 */
    val inheritsFrom: String? = null,
) {
    val isComplete: Boolean get() = jsonPresent && jarPresent
}

/**
 * 按 [PathLayout] 列出并检查本地已安装的版本。
 *
 * 使用 okio [FileSystem]，默认 [FileSystem.SYSTEM]。
 * 完整安装 = version json 与 client jar 均存在。
 */
class InstalledVersionIndex(
    private val fileSystem: FileSystem = FileSystem.SYSTEM,
) {
    /**
     * 仅返回完整安装的版本（json 与 client jar 均存在）。
     * versions 目录不存在或为空时返回空列表（不视为失败）。
     * 仅有 json 或仅有 jar 的目录不会出现在列表中；非目录项将被跳过。
     * 结果按 id 排序，便于测试。
     */
    fun listInstalled(layout: PathLayout): List<InstalledVersionInfo> {
        val versionsPath = layout.versions.toPath()
        val versionsMeta = fileSystem.metadataOrNull(versionsPath)
        if (versionsMeta == null || !versionsMeta.isDirectory) {
            return emptyList()
        }
        return fileSystem.list(versionsPath)
            .asSequence()
            .filter { child -> fileSystem.metadataOrNull(child)?.isDirectory == true }
            .map { it.name }
            .mapNotNull { id ->
                val jsonPresent = isRegularFile(layout.versionJson(id).toPath())
                val jarPresent = isRegularFile(layout.clientJar(id).toPath())
                if (!jsonPresent || !jarPresent) return@mapNotNull null
                // 安装未完成（被中断或存在文件失败）的版本不视为已安装
                if (fileSystem.exists("${layout.versionDir(id)}/.wcl-installing".toPath())) return@mapNotNull null
                readInstalledInfo(
                    versionId = id,
                    layout = layout,
                    jsonPresent = true,
                    jarPresent = true,
                    failOnParseError = false,
                )
            }
            .sortedBy { it.id }
            .toList()
    }

    /**
     * 读取单个版本的基础信息（含 json/jar 是否齐全）。
     *
     * - 该版本目录不存在，或 json 与 jar 均不存在 → [IllegalArgumentException]，消息中包含明确的路径
     * - json 存在但解析失败 → 明确失败（附带原因），不隐式填充 [InstalledVersionInfo.gameVersion]
     * - 仅缺 json 或仅缺 jar（另一个仍存在）→ 返回信息，标志如实反映状态，[InstalledVersionInfo.isComplete] 为 false
     */
    fun inspect(versionId: String, layout: PathLayout): InstalledVersionInfo {
        val versionDir = layout.versionDir(versionId)
        val jsonPath = layout.versionJson(versionId)
        val jarPath = layout.clientJar(versionId)
        val dirMeta = fileSystem.metadataOrNull(versionDir.toPath())
        val jsonPresent = isRegularFile(jsonPath.toPath())
        val jarPresent = isRegularFile(jarPath.toPath())

        if (dirMeta == null || !dirMeta.isDirectory || (!jsonPresent && !jarPresent)) {
            throw IllegalArgumentException(
                "version not found: $versionId (dir=$versionDir, json=$jsonPath, jar=$jarPath)",
            )
        }
        return readInstalledInfo(
            versionId = versionId,
            layout = layout,
            jsonPresent = jsonPresent,
            jarPresent = jarPresent,
            failOnParseError = true,
        )
    }

    private fun readInstalledInfo(
        versionId: String,
        layout: PathLayout,
        jsonPresent: Boolean,
        jarPresent: Boolean,
        failOnParseError: Boolean,
    ): InstalledVersionInfo {
        if (!jsonPresent) {
            return InstalledVersionInfo(
                id = versionId,
                jsonPresent = false,
                jarPresent = jarPresent,
                gameVersion = null,
                type = null,
            )
        }
        val jsonPath = layout.versionJson(versionId)
        val text = try {
            fileSystem.read(jsonPath.toPath()) { readUtf8() }
        } catch (e: Exception) {
            if (failOnParseError) {
                throw IllegalArgumentException(
                    "failed to read version json for $versionId at $jsonPath: ${e.message}",
                    e,
                )
            }
            return InstalledVersionInfo(
                id = versionId,
                jsonPresent = true,
                jarPresent = jarPresent,
                gameVersion = null,
                type = null,
            )
        }
        val parsed = try {
            VersionJson.parse(text)
        } catch (e: Exception) {
            if (failOnParseError) {
                throw IllegalArgumentException(
                    "failed to parse version json for $versionId at $jsonPath: ${e.message}",
                    e,
                )
            }
            return InstalledVersionInfo(
                id = versionId,
                jsonPresent = true,
                jarPresent = jarPresent,
                gameVersion = null,
                type = null,
            )
        }
        val inherited = parsed.inheritsFrom?.trim().orEmpty()
        val gameVersion = inherited.ifEmpty { parsed.clientVersion?.trim().orEmpty().ifEmpty { parsed.id } }
        val type = parsed.type?.takeIf { it.isNotBlank() }?.let { parseVersionType(it) }
        return InstalledVersionInfo(
            id = versionId,
            jsonPresent = true,
            jarPresent = jarPresent,
            gameVersion = gameVersion,
            type = type,
            inheritsFrom = inherited.ifEmpty { null },
        )
    }

    private fun isRegularFile(path: Path): Boolean {
        val meta = fileSystem.metadataOrNull(path) ?: return false
        return !meta.isDirectory
    }
}
