package com.WCL.launcher.core.loader

import com.WCL.launcher.core.version.ManifestEndpoints
import com.WCL.launcher.core.version.VersionJson
import io.ktor.client.HttpClient
import io.ktor.client.request.get
import io.ktor.client.statement.bodyAsText
import io.ktor.http.encodeURLPathPart
import io.ktor.http.isSuccess
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

data class FabricLoaderVersion(val version: String, val stable: Boolean)

/** Fabric 官方 meta 接口：列出加载器版本、获取启动所用的 version json。 */
class FabricMeta(
    private val http: HttpClient,
    private val endpoints: ManifestEndpoints = ManifestEndpoints.Official,
) {
    /** 按接口顺序（新版本在前）；游戏版本不受支持时为空。 */
    suspend fun loaderVersions(gameVersion: String): List<FabricLoaderVersion> =
        parseLoaderList(fetch("$BASE/${gameVersion.encodeURLPathPart()}"))

    suspend fun profileJson(gameVersion: String, loaderVersion: String): String =
        fetch("$BASE/${gameVersion.encodeURLPathPart()}/${loaderVersion.encodeURLPathPart()}/profile/json")

    private suspend fun fetch(url: String): String {
        val response = http.get(endpoints.rewriteDownloadUrl(url))
        check(response.status.isSuccess()) { "Fabric meta HTTP ${response.status.value}: $url" }
        return response.bodyAsText()
    }

    companion object {
        private const val BASE = "https://meta.fabricmc.net/v2/versions/loader"

        fun parseLoaderList(text: String): List<FabricLoaderVersion> =
            VersionJson.json.parseToJsonElement(text).jsonArray.map {
                val loader = it.jsonObject.getValue("loader").jsonObject
                FabricLoaderVersion(
                    version = loader.getValue("version").jsonPrimitive.content,
                    stable = loader["stable"]?.jsonPrimitive?.boolean ?: false,
                )
            }
    }
}
