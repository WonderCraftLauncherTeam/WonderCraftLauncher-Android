package com.WCL.launcher.core.version

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okio.FileSystem
import okio.Path.Companion.toPath

/**
 * 本地夹具清单：读取磁盘上的 `version_manifest_v2.json` 与 `{id}.json`，不发起 HTTP 请求。
 *
 * 目录约定（与 qa/fixtures/manifest 一致）：
 * - `$rootDir/version_manifest_v2.json`
 * - `$rootDir/{id}.json`（如 `1.21.1.json`）
 *
 * [GameVersion.url] 写为本地文件绝对路径（或 `file://`），供安装器后续扩展；本类本身不执行下载。
 */
class FileVersionCatalog(
    rootDir: String,
    private val fileSystem: FileSystem = FileSystem.SYSTEM,
    private val json: Json = Json { ignoreUnknownKeys = true; isLenient = true },
) : VersionCatalog {
    private val root = rootDir.trimEnd('/', '\\').toPath()
    private var cache: List<GameVersion> = emptyList()

    companion object {
        const val MANIFEST_FILE_NAME = "version_manifest_v2.json"

        fun fromRoot(rootDir: String): FileVersionCatalog = FileVersionCatalog(rootDir)
    }

    override suspend fun listVersions(): List<GameVersion> {
        if (cache.isEmpty()) {
            resolveManifest(ManifestSource.FILE)
        }
        return cache
    }

    override suspend fun resolveManifest(source: ManifestSource): List<GameVersion> {
        if (source != ManifestSource.FILE) {
            throw IllegalArgumentException(
                "FileVersionCatalog 仅支持 ManifestSource.FILE；" +
                    "OFFICIAL/MIRROR 请使用 HttpVersionCatalog（LauncherCore.default）",
            )
        }
        val manifestPath = root / MANIFEST_FILE_NAME
        if (!fileSystem.exists(manifestPath)) {
            throw IllegalStateException("夹具清单不存在：$manifestPath")
        }
        val text = fileSystem.read(manifestPath) { readUtf8() }
        val rootObj = json.parseToJsonElement(text).jsonObject
        val versions = rootObj["versions"]?.jsonArray.orEmpty().mapNotNull { el ->
            val o = el.jsonObject
            val id = o["id"]?.jsonPrimitive?.content ?: return@mapNotNull null
            val localJson = root / "$id.json"
            val localUrl = if (fileSystem.exists(localJson)) {
                localJson.toString()
            } else {
                // 夹具目录不一定包含每个版本的 JSON；清单中的 url 仅作为元数据保留，fetch 仍只读取本地文件
                o["url"]?.jsonPrimitive?.content
            }
            GameVersion(
                id = id,
                type = parseVersionType(o["type"]?.jsonPrimitive?.content),
                releaseTime = o["releaseTime"]?.jsonPrimitive?.content,
                url = localUrl,
                sha1 = o["sha1"]?.jsonPrimitive?.content,
            )
        }
        cache = versions
        return versions
    }

    override suspend fun findById(id: String): GameVersion? {
        if (cache.isEmpty()) listVersions()
        return cache.find { it.id == id }
    }

    override suspend fun fetchVersionJson(id: String): String? {
        val localPath = root / "$id.json"
        if (!fileSystem.exists(localPath)) {
            // 不发起 HTTP 请求；若清单中的 url 为本地路径，也可再尝试一次
            val meta = findById(id) ?: return null
            val url = meta.url ?: return null
            val alt = when {
                url.startsWith("file://") -> url.removePrefix("file://").toPath()
                url.startsWith("/") || (url.length > 2 && url[1] == ':') -> url.toPath()
                else -> return null
            }
            if (!fileSystem.exists(alt)) return null
            return fileSystem.read(alt) { readUtf8() }
        }
        return fileSystem.read(localPath) { readUtf8() }
    }
}
