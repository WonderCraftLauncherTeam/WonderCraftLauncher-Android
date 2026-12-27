package com.WCL.launcher.core.auth

import io.ktor.client.HttpClient
import io.ktor.client.request.get
import io.ktor.client.statement.bodyAsText
import io.ktor.http.isSuccess
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/** authlib-injector（AGPL-3.0）不随启动器打包，首次使用时从官方源或镜像下载。 */
object AuthlibInjector {
    data class Artifact(val version: String, val url: String, val sha256: String)

    private val INDEXES = listOf(
        "https://authlib-injector.yushi.moe/artifact/latest.json",
        "https://bmclapi2.bangbang93.com/mirrors/authlib-injector/artifact/latest.json",
    )

    /** 依次尝试官方源与镜像，返回各自提供的最新版本信息。 */
    suspend fun latest(http: HttpClient): List<Artifact> = INDEXES.mapNotNull { index ->
        runCatching {
            val response = http.get(index)
            check(response.status.isSuccess())
            parse(response.bodyAsText())
        }.getOrNull()
    }

    fun parse(text: String): Artifact {
        val json = Json.parseToJsonElement(text).jsonObject
        return Artifact(
            version = json.getValue("version").jsonPrimitive.content,
            url = json.getValue("download_url").jsonPrimitive.content,
            sha256 = json.getValue("checksums").jsonObject.getValue("sha256").jsonPrimitive.content.lowercase(),
        )
    }

    /** 游戏 JVM 需要附加的参数。预取 [metadata] 后，游戏启动时无需再联网查询服务器信息。 */
    @OptIn(kotlin.io.encoding.ExperimentalEncodingApi::class)
    fun jvmArgs(jarPath: String, apiRoot: String, metadata: String): List<String> = listOf(
        "-javaagent:$jarPath=$apiRoot",
        "-Dauthlibinjector.yggdrasil.prefetched=" +
            kotlin.io.encoding.Base64.encode(metadata.encodeToByteArray()),
    )
}
