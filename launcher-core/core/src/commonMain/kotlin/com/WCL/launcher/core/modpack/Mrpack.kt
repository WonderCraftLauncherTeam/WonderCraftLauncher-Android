package com.WCL.launcher.core.modpack

import com.WCL.launcher.core.version.VersionJson
import io.ktor.http.Url
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/**
 * Modrinth 整合包（.mrpack）里的 `modrinth.index.json`。
 * 按公开的格式规范解析；路径与下载地址来自整合包作者，逐项检查。
 */
data class Mrpack(
    val name: String,
    val gameVersion: String,
    /** fabric / forge / neoforge / quilt；纯原版为 null。 */
    val loader: String?,
    val loaderVersion: String?,
    val files: List<File>,
) {
    data class File(val path: String, val sha1: String, val url: String)

    companion object {
        const val INDEX = "modrinth.index.json"

        /** 覆盖目录，按此顺序解压，后者覆盖前者。 */
        val OVERRIDES = listOf("overrides/", "client-overrides/")

        private val LOADERS = mapOf(
            "fabric-loader" to "fabric",
            "forge" to "forge",
            "neoforge" to "neoforge",
            "quilt-loader" to "quilt",
        )

        /** 规范规定的下载域名。 */
        private val HOSTS = setOf("cdn.modrinth.com", "github.com", "raw.githubusercontent.com", "gitlab.com")

        fun parse(text: String): Mrpack {
            val root = VersionJson.json.parseToJsonElement(text).jsonObject
            require(root.text("game") == "minecraft") { "该文件不是 Minecraft 整合包" }
            val deps = root["dependencies"]?.jsonObject ?: error("整合包未声明游戏版本")
            val loader = LOADERS.entries.firstOrNull { it.key in deps }
            val files = root["files"]?.jsonArray.orEmpty().mapNotNull { element ->
                val o = element.jsonObject
                // 仅服务端使用的文件不下载
                if (o["env"]?.jsonObject?.text("client") == "unsupported") return@mapNotNull null
                val path = o.text("path") ?: error("整合包中有文件缺少路径")
                require(isSafePath(path)) { "整合包中存在不安全的路径：$path" }
                val url = o["downloads"]?.jsonArray.orEmpty()
                    .mapNotNull { it.jsonPrimitive.contentOrNull }
                    .firstOrNull(::isAllowedUrl)
                    ?: error("整合包中的文件没有可信的下载地址：$path")
                val sha1 = o["hashes"]?.jsonObject?.text("sha1") ?: error("整合包中的文件缺少校验值：$path")
                File(path, sha1, url)
            }
            return Mrpack(
                name = root.text("name").orEmpty(),
                gameVersion = deps.text("minecraft") ?: error("整合包未声明游戏版本"),
                loader = loader?.value,
                loaderVersion = loader?.let { deps.text(it.key) },
                files = files,
            )
        }

        /** 仅接受目录内的相对路径。 */
        fun isSafePath(path: String): Boolean =
            path.isNotEmpty() && '\\' !in path && ':' !in path && '\u0000' !in path &&
                path.split('/').none { it.isEmpty() || it == "." || it == ".." }

        private fun isAllowedUrl(url: String): Boolean =
            url.startsWith("https://") && runCatching { Url(url).host }.getOrNull() in HOSTS

        private fun JsonObject.text(key: String): String? = this[key]?.jsonPrimitive?.contentOrNull
    }
}
