package com.WCL.launcher.core.auth

import com.WCL.launcher.core.net.createLauncherHttpClient
import io.ktor.client.request.get
import io.ktor.client.statement.readBytes
import io.ktor.http.isSuccess
import okio.ByteString.Companion.toByteString

/** 面向应用层的门面：自行持有 HTTP 客户端，应用层无需直接接触网络库。 */
class AuthService {
    private val http = createLauncherHttpClient()
    val yggdrasil = Yggdrasil(http)

    fun microsoft(clientId: String) = MicrosoftAuth(http, clientId)

    /** 下载 authlib-injector 并校验 SHA-256；官方源失败时切换至镜像。 */
    suspend fun downloadInjector(): ByteArray {
        for (artifact in AuthlibInjector.latest(http)) {
            val bytes = runCatching {
                val response = http.get(artifact.url)
                check(response.status.isSuccess())
                response.readBytes()
            }.getOrNull() ?: continue
            if (bytes.toByteString().sha256().hex() == artifact.sha256) return bytes
        }
        throw YggdrasilException("下载 authlib-injector 失败，请检查网络后重试")
    }

    /** 下载角色的皮肤 PNG；无皮肤或获取失败时返回 null。 */
    suspend fun downloadSkin(apiRoot: String, profileId: String): ByteArray? {
        var url = yggdrasil.skinUrl(apiRoot, profileId) ?: return null
        // 部分皮肤站提供的是 http 地址，而安卓默认不允许明文传输
        if (url.startsWith("http://") && !apiRoot.startsWith("http://")) url = "https://" + url.removePrefix("http://")
        val response = http.get(url)
        if (!response.status.isSuccess()) return null
        return response.readBytes().takeIf { it.size <= MAX_SKIN_BYTES }
    }

    /** 按皮肤图片的完整地址下载（用于微软账户）。 */
    suspend fun downloadSkinUrl(url: String): ByteArray? {
        val safe = if (url.startsWith("http://")) "https://" + url.removePrefix("http://") else url
        val response = http.get(safe)
        if (!response.status.isSuccess()) return null
        return response.readBytes().takeIf { it.size <= MAX_SKIN_BYTES }
    }

    fun close() = http.close()

    private companion object {
        const val MAX_SKIN_BYTES = 4 * 1024 * 1024
    }
}
