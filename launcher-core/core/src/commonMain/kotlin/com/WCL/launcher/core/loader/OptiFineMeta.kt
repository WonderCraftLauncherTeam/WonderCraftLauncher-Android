package com.WCL.launcher.core.loader

import com.WCL.launcher.core.version.VersionJson
import io.ktor.client.HttpClient
import io.ktor.client.request.get
import io.ktor.client.statement.bodyAsText
import io.ktor.http.isSuccess
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

data class OptiFineVersion(val gameVersion: String, val type: String, val patch: String) {
    val preview: Boolean get() = patch.startsWith("pre") || patch.startsWith("alpha")

    /** 界面中显示并用于选择的名称，如 `HD_U_J1` 或 `HD_U_J1_pre10`。 */
    val label: String get() = "${type}_$patch"

    val downloadUrl: String get() = "${OptiFineMeta.BASE}/$gameVersion/$type/$patch"
}

/** OptiFine 官方没有下载接口，版本列表与安装包取自 BMCLAPI 镜像。 */
class OptiFineMeta(private val http: HttpClient) {

    /** 正式版在前，各类别内新版本在前。 */
    suspend fun versions(gameVersion: String): List<OptiFineVersion> {
        // 镜像将 1.8、1.9 记录为 1.8.0、1.9.0
        val key = if (gameVersion == "1.8" || gameVersion == "1.9") "$gameVersion.0" else gameVersion
        val response = http.get("$BASE/$key")
        check(response.status.isSuccess()) { "OptiFine 列表 HTTP ${response.status.value}" }
        return parse(response.bodyAsText())
    }

    companion object {
        const val BASE = "https://bmclapi2.bangbang93.com/optifine"
        private val SAFE = Regex("[A-Za-z0-9._-]+")

        fun parse(text: String): List<OptiFineVersion> =
            VersionJson.json.parseToJsonElement(text).jsonArray.mapNotNull { element ->
                val o = element.jsonObject
                fun value(key: String) = o[key]?.jsonPrimitive?.content?.takeIf(SAFE::matches)
                OptiFineVersion(
                    gameVersion = value("mcversion") ?: return@mapNotNull null,
                    type = value("type") ?: return@mapNotNull null,
                    patch = value("patch") ?: return@mapNotNull null,
                )
            }.sortedWith(
                compareBy<OptiFineVersion> { it.preview }
                    .thenByDescending { it.type }
                    // pre9 < pre10
                    .thenByDescending { it.patch.filter(Char::isDigit).toIntOrNull() ?: 0 }
                    .thenByDescending { it.patch },
            )
    }
}
