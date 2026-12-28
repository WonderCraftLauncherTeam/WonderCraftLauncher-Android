package com.WCL.launcher.core.auth

import io.ktor.client.HttpClient
import io.ktor.client.request.get
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.Url
import io.ktor.http.contentType
import io.ktor.http.isSuccess
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject

data class GameProfile(val id: String, val name: String)

/** 认证服务器信息。[metadata] 为原始响应，启动时原样提供给 authlib-injector 用于预取。 */
data class AuthServer(val apiRoot: String, val name: String, val metadata: String)

data class YggdrasilTokens(
    val accessToken: String,
    val clientToken: String,
    /** 令牌已绑定的角色；账户下有多个角色且尚未选择时为 null。 */
    val selected: GameProfile?,
    val available: List<GameProfile>,
) {
    override fun toString(): String = "YggdrasilTokens(selected=$selected, available=$available)"
}

/** [rejected] 表示服务器明确拒绝（密码错误、令牌失效），以区别于网络或服务器故障。 */
class YggdrasilException(message: String, val rejected: Boolean = false) : Exception(message)

/**
 * authlib-injector 的 Yggdrasil 外置登录协议。
 * 自主实现，依据 authlib-injector 公开的服务端技术规范。
 */
class Yggdrasil(private val http: HttpClient) {

    /** 根据用户填写的地址定位 API 根路径，并读取服务器元数据（支持 API 地址指示 ALI）。 */
    suspend fun locate(input: String): AuthServer {
        var url = normalizeUrl(input)
        var response = send { http.get(url) }
        val indicated = response.headers[ALI_HEADER]
        if (indicated != null) {
            val target = normalizeUrl(resolve(url, indicated))
            if (target != url) {
                url = target
                response = send { http.get(url) }
            }
        }
        val text = response.bodyAsText()
        val meta = parse(text)?.get("meta") as? JsonObject
        if (!response.status.isSuccess() || meta == null) {
            throw YggdrasilException("该地址不是外置登录服务器：$url")
        }
        return AuthServer(url, meta.text("serverName") ?: Url(url).host, text)
    }

    suspend fun authenticate(
        apiRoot: String,
        username: String,
        password: String,
        clientToken: String,
    ): YggdrasilTokens = tokens(
        post(
            "$apiRoot/authserver/authenticate",
            buildJsonObject {
                put("username", username)
                put("password", password)
                put("clientToken", clientToken)
                put("requestUser", false)
                putJsonObject("agent") {
                    put("name", "Minecraft")
                    put("version", 1)
                }
            },
        ),
        clientToken,
    )

    suspend fun validate(apiRoot: String, accessToken: String, clientToken: String): Boolean =
        try {
            post("$apiRoot/authserver/validate", tokenBody(accessToken, clientToken))
            true
        } catch (e: YggdrasilException) {
            if (!e.rejected) throw e
            false
        }

    /** 刷新令牌。[select] 用于多角色账户首次绑定角色。 */
    suspend fun refresh(
        apiRoot: String,
        accessToken: String,
        clientToken: String,
        select: GameProfile? = null,
    ): YggdrasilTokens = tokens(
        post(
            "$apiRoot/authserver/refresh",
            tokenBody(accessToken, clientToken) { profile ->
                if (select != null) {
                    profile.putJsonObject("selectedProfile") {
                        put("id", select.id)
                        put("name", select.name)
                    }
                }
            },
        ),
        clientToken,
    )

    /** 角色当前的皮肤图片地址；未设置皮肤时返回 null。 */
    suspend fun skinUrl(apiRoot: String, profileId: String): String? {
        val response = send { http.get("$apiRoot/sessionserver/session/minecraft/profile/$profileId") }
        if (!response.status.isSuccess()) return null
        val properties = parse(response.bodyAsText())?.get("properties") as? JsonArray ?: return null
        val textures = properties.filterIsInstance<JsonObject>()
            .firstOrNull { it.text("name") == "textures" }
            ?.text("value") ?: return null
        val decoded = runCatching { decodeBase64(textures) }.getOrNull() ?: return null
        val skin = (parse(decoded)?.get("textures") as? JsonObject)?.get("SKIN") as? JsonObject
        return skin?.text("url")
    }

    @OptIn(kotlin.io.encoding.ExperimentalEncodingApi::class)
    private fun decodeBase64(text: String): String = kotlin.io.encoding.Base64.decode(text).decodeToString()

    private fun tokenBody(
        accessToken: String,
        clientToken: String,
        extra: (kotlinx.serialization.json.JsonObjectBuilder) -> Unit = {},
    ): JsonObject = buildJsonObject {
        put("accessToken", accessToken)
        put("clientToken", clientToken)
        extra(this)
    }

    private suspend fun post(url: String, body: JsonObject): JsonObject? {
        val response = send {
            http.post(url) {
                contentType(ContentType.Application.Json)
                setBody(body.toString())
            }
        }
        val json = parse(response.bodyAsText())
        if (response.status.isSuccess()) return json
        val code = response.status.value
        val message = json?.text("errorMessage") ?: "服务器返回 HTTP $code"
        // 429 表示请求被限流，并不意味着令牌或密码有误
        throw YggdrasilException(message, rejected = code in 400..499 && code != 429)
    }

    private suspend fun send(block: suspend () -> HttpResponse): HttpResponse =
        try {
            block()
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            throw YggdrasilException(com.WCL.launcher.core.net.describeNetworkFailure("认证服务器", e))
        }

    private fun tokens(json: JsonObject?, clientToken: String): YggdrasilTokens {
        val access = json?.text("accessToken") ?: throw YggdrasilException("认证服务器返回的内容缺少 accessToken")
        return YggdrasilTokens(
            accessToken = access,
            clientToken = json.text("clientToken") ?: clientToken,
            selected = profile(json["selectedProfile"]),
            available = (json["availableProfiles"] as? JsonArray).orEmpty().mapNotNull(::profile),
        )
    }

    private fun profile(element: JsonElement?): GameProfile? {
        val obj = element as? JsonObject ?: return null
        return GameProfile(obj.text("id") ?: return null, obj.text("name") ?: return null)
    }

    private fun parse(text: String): JsonObject? =
        runCatching { Json.parseToJsonElement(text) as? JsonObject }.getOrNull()

    private fun JsonObject.text(key: String): String? =
        (this[key] as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotBlank() }

    companion object {
        private const val ALI_HEADER = "X-Authlib-Injector-API-Location"
        private val LOOPBACK = setOf("localhost", "127.0.0.1")

        /** 补全 https://、去除结尾斜杠；密码需经网络传输，除本机外不接受明文 http。 */
        fun normalizeUrl(input: String): String {
            val trimmed = input.trim()
            if (trimmed.isEmpty()) throw YggdrasilException("请填写认证服务器地址")
            val full = if ("://" in trimmed) trimmed else "https://$trimmed"
            val url = runCatching { Url(full) }.getOrNull()
                ?: throw YggdrasilException("认证服务器地址格式不正确：$trimmed")
            val scheme = url.protocol.name
            if (scheme != "https" && !(scheme == "http" && url.host in LOOPBACK)) {
                throw YggdrasilException("认证服务器必须使用 https")
            }
            return full.trimEnd('/')
        }

        /** ALI 可以是绝对地址，也可以是相对于当前页面的路径。 */
        private fun resolve(base: String, location: String): String {
            if ("://" in location) return location
            val url = Url(base)
            val port = if (url.port == url.protocol.defaultPort) "" else ":${url.port}"
            val origin = "${url.protocol.name}://${url.host}$port"
            if (location.startsWith("/")) return origin + location
            return base.substringBeforeLast('/', base).let { parent ->
                (if (parent.length < origin.length) origin else parent) + "/" + location.removePrefix("./")
            }
        }
    }
}
