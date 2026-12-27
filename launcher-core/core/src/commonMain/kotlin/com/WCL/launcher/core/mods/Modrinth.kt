package com.WCL.launcher.core.mods

import com.WCL.launcher.core.version.VersionJson
import io.ktor.http.encodeURLParameter
import io.ktor.http.encodeURLPathPart
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long

data class ModSummary(val projectId: String, val title: String, val description: String, val downloads: Long)

data class ModFile(
    val projectId: String,
    val versionNumber: String,
    val fileName: String,
    val url: String,
    val sha1: String?,
    /** 必需前置的 project id；仅提供 version id 的放在 [requiredVersionIds]。 */
    val requiredProjectIds: List<String>,
    val requiredVersionIds: List<String>,
    val gameVersions: List<String> = emptyList(),
    /** release / beta / alpha */
    val type: String = "release",
)

/** Modrinth 上的资源类型；[extensions] 为允许保存的文件后缀。 */
enum class ContentType(val projectType: String, val extensions: List<String>) {
    Mod("mod", listOf(".jar")),
    ResourcePack("resourcepack", listOf(".zip")),
    Shader("shader", listOf(".zip")),
    Modpack("modpack", listOf(".mrpack")),
}

/** Modrinth 公开接口（v2）。[fetch] 返回响应正文，非 2xx 时应抛出异常。 */
class Modrinth(private val fetch: suspend (String) -> String) {

    /** 关键词为空时按下载量列出热门项目。不按游戏版本过滤，版本在下载时选择。 */
    suspend fun search(
        query: String,
        limit: Int = 30,
        loader: String = "fabric",
        type: ContentType = ContentType.Mod,
    ): List<ModSummary> {
        // 仅 mod 按加载器筛选
        val byLoader = if (type == ContentType.Mod) """,["categories:$loader"]""" else ""
        val facets = """[["project_type:${type.projectType}"]$byLoader]"""
        val index = if (query.isBlank()) "downloads" else "relevance"
        return parseSearch(
            fetch(
                "$BASE/search?query=${query.trim().encodeURLParameter()}" +
                    "&facets=${facets.encodeURLParameter()}&index=$index&limit=$limit",
            ),
        )
    }

    /** 该项目适配 [loader] 的全部版本，新发布的在前。 */
    suspend fun versions(
        projectId: String,
        gameVersion: String? = null,
        loader: String = "fabric",
        type: ContentType = ContentType.Mod,
    ): List<ModFile> {
        val filters = listOfNotNull(
            if (type == ContentType.Mod) "loaders=" + """["$loader"]""".encodeURLParameter() else null,
            gameVersion?.let { "game_versions=" + """["$it"]""".encodeURLParameter() },
        )
        val query = if (filters.isEmpty()) "" else filters.joinToString("&", prefix = "?")
        return parseVersions(fetch("$BASE/project/${projectId.encodeURLPathPart()}/version$query"), type)
    }

    /**
     * 下载 [root] 所需的文件：其本身及全部必需前置（按 [gameVersion] 取最新版本）。
     * [installed] 中已有的前置不再重复下载；任一前置没有适配版本则整体失败。
     */
    suspend fun plan(
        root: ModFile,
        gameVersion: String,
        installed: Set<String> = emptySet(),
        loader: String = "fabric",
    ): List<ModFile> {
        val result = mutableListOf(root)
        val seen = mutableSetOf(root.projectId)
        val queue = ArrayDeque<String>()
        suspend fun enqueue(file: ModFile) {
            queue.addAll(file.requiredProjectIds)
            for (versionId in file.requiredVersionIds) {
                val version = VersionJson.json.parseToJsonElement(
                    fetch("$BASE/version/${versionId.encodeURLPathPart()}"),
                ).jsonObject
                queue.add(version.getValue("project_id").jsonPrimitive.content)
            }
        }
        enqueue(root)
        while (queue.isNotEmpty()) {
            val id = queue.removeFirst()
            if (!seen.add(id) || id in installed) continue
            val all = versions(id, gameVersion, loader)
            val file = all.firstOrNull { it.type == "release" } ?: all.firstOrNull()
                ?: error("前置 $id 没有适配 $loader $gameVersion 的版本")
            result += file
            enqueue(file)
        }
        return result
    }

    companion object {
        private const val BASE = "https://api.modrinth.com/v2"

        fun parseSearch(text: String): List<ModSummary> =
            VersionJson.json.parseToJsonElement(text).jsonObject.getValue("hits").jsonArray.map {
                val o = it.jsonObject
                ModSummary(
                    projectId = o.str("project_id") ?: error("project_id"),
                    title = o.str("title").orEmpty(),
                    description = o.str("description").orEmpty(),
                    downloads = o["downloads"]?.jsonPrimitive?.long ?: 0,
                )
            }

        fun parseVersions(text: String, type: ContentType = ContentType.Mod): List<ModFile> =
            VersionJson.json.parseToJsonElement(text).jsonArray.mapNotNull { parseVersion(it.jsonObject, type) }

        private fun parseVersion(v: JsonObject, type: ContentType): ModFile? {
            val files = v.getValue("files").jsonArray.map { it.jsonObject }
            val file = files.firstOrNull { it["primary"]?.jsonPrimitive?.boolean == true } ?: files.firstOrNull()
                ?: return null
            val name = file.str("filename").orEmpty()
            // 文件名来自服务器，不得写入目标目录之外
            require(!name.startsWith(".") && name.none { it == '/' || it == '\\' }) { "unsafe file name: '$name'" }
            // 部分旧版本传入的是其他格式，直接跳过即可
            if (type.extensions.none { name.endsWith(it, ignoreCase = true) }) return null
            val required = v["dependencies"]?.jsonArray.orEmpty()
                .map { it.jsonObject }
                .filter { it.str("dependency_type") == "required" }
            return ModFile(
                projectId = v.str("project_id") ?: error("project_id"),
                versionNumber = v.str("version_number").orEmpty(),
                fileName = name,
                url = file.str("url") ?: error("file url"),
                sha1 = file["hashes"]?.jsonObject?.str("sha1"),
                requiredProjectIds = required.mapNotNull { it.str("project_id") },
                requiredVersionIds = required.filter { it.str("project_id") == null }.mapNotNull { it.str("version_id") },
                gameVersions = v["game_versions"]?.jsonArray.orEmpty().map { it.jsonPrimitive.content },
                type = v.str("version_type") ?: "release",
            )
        }

        private fun JsonObject.str(key: String): String? = this[key]?.jsonPrimitive?.contentOrNull
    }
}
