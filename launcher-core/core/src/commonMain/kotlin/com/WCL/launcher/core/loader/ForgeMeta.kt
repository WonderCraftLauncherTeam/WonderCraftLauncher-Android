package com.WCL.launcher.core.loader

import com.WCL.launcher.core.version.ManifestEndpoints
import io.ktor.client.HttpClient
import io.ktor.client.request.get
import io.ktor.client.statement.bodyAsText
import io.ktor.http.isSuccess

/** Forge / NeoForge 的版本列表与安装器地址，数据来自两者各自的 maven 仓库。 */
class ForgeMeta(
    private val http: HttpClient,
    private val endpoints: ManifestEndpoints = ManifestEndpoints.Official,
) {
    /** 新版本在前；游戏版本不受支持时为空。 */
    suspend fun forgeVersions(gameVersion: String): List<String> =
        parseForgeVersions(fetch("$FORGE/maven-metadata.xml"), gameVersion)

    suspend fun neoForgeVersions(gameVersion: String): List<String> {
        val prefix = neoForgePrefix(gameVersion) ?: return emptyList()
        return parseNeoForgeVersions(fetch(NEOFORGE_LIST), prefix)
    }

    private suspend fun fetch(url: String): String {
        val response = http.get(endpoints.rewriteDownloadUrl(url))
        check(response.status.isSuccess()) { "HTTP ${response.status.value}: $url" }
        return response.bodyAsText()
    }

    companion object {
        private const val FORGE = "https://maven.minecraftforge.net/net/minecraftforge/forge"
        private const val NEOFORGE = "https://maven.neoforged.net/releases/net/neoforged/neoforge"
        private const val NEOFORGE_LIST =
            "https://maven.neoforged.net/api/maven/versions/releases/net/neoforged/neoforge"

        fun forgeInstallerUrl(gameVersion: String, forge: String): String =
            "$FORGE/$gameVersion-$forge/forge-$gameVersion-$forge-installer.jar"

        fun neoForgeInstallerUrl(version: String): String = "$NEOFORGE/$version/neoforge-$version-installer.jar"

        /** 仅支持带命令行客户端安装功能的安装器：1.12.2 与 1.13 及以后版本。 */
        fun forgeSupports(gameVersion: String): Boolean =
            gameVersion == "1.12.2" || compareVersions(gameVersion, "1.13") >= 0

        fun parseForgeVersions(metadata: String, gameVersion: String): List<String> {
            if (!forgeSupports(gameVersion)) return emptyList()
            val prefix = "<version>$gameVersion-"
            return metadata.split('\n')
                .map { it.trim() }
                .filter { it.startsWith(prefix) }
                .map { it.removePrefix(prefix).removeSuffix("</version>") }
                .sortedWith { a, b -> compareVersions(b, a) }
        }

        /** 1.21.1 → "21.1."，1.21 → "21.0."，26.1 → "26.1.0."。1.20.2 之前没有独立的 neoforge 包。 */
        fun neoForgePrefix(gameVersion: String): String? {
            val parts = gameVersion.split('.').map { it.toIntOrNull() ?: return null }
            return when {
                parts.size < 2 -> null
                parts[0] >= 26 -> "${parts[0]}.${parts[1]}.${parts.getOrElse(2) { 0 }}."
                compareVersions(gameVersion, "1.20.2") < 0 -> null
                else -> "${parts[1]}.${parts.getOrElse(2) { 0 }}."
            }
        }

        fun parseNeoForgeVersions(list: String, prefix: String): List<String> =
            Regex("\"([^\"]+)\"").findAll(list.substringAfter('['))
                .map { it.groupValues[1] }
                .filter { it.startsWith(prefix) }
                .toList()
                .sortedWith { a, b -> compareVersions(b, a) }

        /** 按数字段比较；"-beta" 等后缀排在同版本号的正式版之前（视为更旧）。 */
        fun compareVersions(a: String, b: String): Int {
            val x = a.substringBefore('-').split('.').map { it.toIntOrNull() ?: 0 }
            val y = b.substringBefore('-').split('.').map { it.toIntOrNull() ?: 0 }
            for (i in 0 until maxOf(x.size, y.size)) {
                val diff = x.getOrElse(i) { 0 }.compareTo(y.getOrElse(i) { 0 })
                if (diff != 0) return diff
            }
            return ('-' !in a).compareTo('-' !in b)
        }
    }
}
