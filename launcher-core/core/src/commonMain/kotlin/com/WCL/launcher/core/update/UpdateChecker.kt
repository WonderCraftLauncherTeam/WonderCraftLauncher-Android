package com.WCL.launcher.core.update

import com.WCL.launcher.core.net.describeNetworkFailure
import io.ktor.client.HttpClient
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.statement.bodyAsText
import io.ktor.http.isSuccess
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive

/** GitHub 上的一个发布版本。 */
data class ReleaseInfo(
    val tag: String,
    val title: String,
    val notes: String,
    val url: String,
    val prerelease: Boolean,
)

/** 检查更新的结果。 */
sealed interface UpdateResult {
    /** 当前已是同一版本路线中的最新版本。 */
    data class UpToDate(val latestTag: String?) : UpdateResult

    data class Available(val release: ReleaseInfo) : UpdateResult

    data class Failed(val message: String) : UpdateResult
}

/**
 * 从 GitHub 检查启动器更新。
 *
 * 版本号形如 `b1.0.1`（beta）或 `a26.12.27.1`（alpha）：首字母表示版本路线，其后为以点分隔的数字。
 * 只在同一路线内比较，避免 beta 用户被提示更新到 alpha 版本。
 * 请求中不包含任何用户或设备信息。
 */
object UpdateChecker {
    const val DEFAULT_REPO = "WonderCraftLauncherTeam/WonderCraftLauncher-Android"

    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    private class Parsed(val channel: Char, val numbers: List<Int>)

    private fun parse(version: String): Parsed? {
        val m = Regex("""^([A-Za-z])(\d+(?:\.\d+){0,5})""").find(version.trim()) ?: return null
        return Parsed(m.groupValues[1].lowercase()[0], m.groupValues[2].split('.').map { it.toInt() })
    }

    /** 比较两个版本号；路线不同或无法解析时返回 null。 */
    fun compare(a: String, b: String): Int? {
        val x = parse(a) ?: return null
        val y = parse(b) ?: return null
        if (x.channel != y.channel) return null
        for (i in 0 until maxOf(x.numbers.size, y.numbers.size)) {
            val c = x.numbers.getOrElse(i) { 0 }.compareTo(y.numbers.getOrElse(i) { 0 })
            if (c != 0) return c
        }
        return 0
    }

    /** 解析发布列表，忽略草稿。 */
    fun parseReleases(text: String): List<ReleaseInfo> {
        val array = json.parseToJsonElement(text) as? JsonArray ?: return emptyList()
        return array.mapNotNull { element ->
            val o = element as? JsonObject ?: return@mapNotNull null
            if (o["draft"]?.jsonPrimitive?.booleanOrNull == true) return@mapNotNull null
            val tag = o["tag_name"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
            ReleaseInfo(
                tag = tag,
                title = o["name"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() } ?: tag,
                notes = o["body"]?.jsonPrimitive?.contentOrNull.orEmpty(),
                url = o["html_url"]?.jsonPrimitive?.contentOrNull.orEmpty(),
                prerelease = o["prerelease"]?.jsonPrimitive?.booleanOrNull == true,
            )
        }
    }

    /** 同一路线中比 [current] 更新的最高版本；没有则返回 null。 */
    fun newest(current: String, releases: List<ReleaseInfo>): ReleaseInfo? {
        var best: ReleaseInfo? = null
        for (release in releases) {
            if ((compare(release.tag, current) ?: continue) <= 0) continue
            if (best == null || (compare(release.tag, best.tag) ?: 0) > 0) best = release
        }
        return best
    }

    /** 同一路线中的最高版本（用于提示“已是最新”时显示）。 */
    private fun latestInChannel(current: String, releases: List<ReleaseInfo>): String? =
        releases.filter { compare(it.tag, current) != null }
            .maxWithOrNull { a, b -> compare(a.tag, b.tag) ?: 0 }?.tag

    /** 使用内置的网络客户端检查更新，调用方无需依赖 Ktor。 */
    suspend fun checkWithDefaultClient(current: String, repo: String = DEFAULT_REPO): UpdateResult {
        val http = com.WCL.launcher.core.net.createLauncherHttpClient()
        try {
            return check(http, current, repo)
        } finally {
            http.close()
        }
    }

    suspend fun check(http: HttpClient, current: String, repo: String = DEFAULT_REPO): UpdateResult {
        val text = try {
            val response = http.get("https://api.github.com/repos/$repo/releases?per_page=30") {
                header("Accept", "application/vnd.github+json")
            }
            if (!response.status.isSuccess()) {
                val hint = when (response.status.value) {
                    403, 429 -> "访问过于频繁，请稍后再试"
                    404 -> "未找到发布信息"
                    else -> "请稍后重试"
                }
                return UpdateResult.Failed("GitHub 返回 HTTP ${response.status.value}：$hint。")
            }
            response.bodyAsText()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            return UpdateResult.Failed(describeNetworkFailure("GitHub", e))
        }
        val releases = try {
            parseReleases(text)
        } catch (e: Exception) {
            return UpdateResult.Failed("无法解析 GitHub 返回的发布信息，请稍后重试。")
        }
        return newest(current, releases)?.let { UpdateResult.Available(it) }
            ?: UpdateResult.UpToDate(latestInChannel(current, releases))
    }
}
