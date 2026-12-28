package com.WCL.launcher.core.auth

import io.ktor.client.HttpClient
import io.ktor.client.request.forms.submitForm
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.contentType
import io.ktor.http.isSuccess
import io.ktor.http.parameters
import kotlinx.coroutines.delay
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject

data class MicrosoftDeviceCode(
    val userCode: String,
    val deviceCode: String,
    val verificationUri: String,
    val expiresInSeconds: Int,
    val intervalSeconds: Int,
)

data class MicrosoftTokens(val accessToken: String, val refreshToken: String) {
    override fun toString() = "MicrosoftTokens(…)"
}

data class MinecraftLogin(
    val accessToken: String,
    val expiresInSeconds: Int,
    val profileId: String,
    val profileName: String,
    val skinUrl: String?,
) {
    override fun toString() = "MinecraftLogin(profile=$profileName)"
}

/**
 * [rejected] 表示服务器明确拒绝（授权被拒绝、刷新令牌失效、账户未购买游戏），
 * 以区别于网络故障；遇网络故障时保留已保存的登录信息继续使用。
 */
class MicrosoftAuthException(message: String, val rejected: Boolean = false) : Exception(message)

/**
 * 微软正版登录：设备码流程 → Xbox Live → XSTS → Minecraft 服务。
 * 自主实现，依据微软、Xbox 与 Mojang 公开的接口说明。
 * [clientId] 为在 Azure 注册的“公共客户端”应用 ID（并非机密信息）。
 */
class MicrosoftAuth(private val http: HttpClient, private val clientId: String) {

    suspend fun requestDeviceCode(): MicrosoftDeviceCode {
        val response = send {
            http.submitForm(DEVICE_CODE_URL, parameters {
                append("client_id", clientId)
                append("scope", SCOPE)
            })
        }
        val json = parse(response.bodyAsText())
        if (!response.status.isSuccess() || json == null) throw oauthError(json, response.status.value)
        return MicrosoftDeviceCode(
            userCode = json.text("user_code") ?: throw MicrosoftAuthException("微软返回的内容缺少 user_code"),
            deviceCode = json.text("device_code") ?: throw MicrosoftAuthException("微软返回的内容缺少 device_code"),
            verificationUri = json.text("verification_uri") ?: "https://www.microsoft.com/link",
            expiresInSeconds = json.int("expires_in") ?: 900,
            intervalSeconds = (json.int("interval") ?: 5).coerceAtLeast(1),
        )
    }

    /** 等待用户在浏览器中输入验证码。协程被取消时停止等待。 */
    suspend fun pollToken(code: MicrosoftDeviceCode): MicrosoftTokens {
        var interval = code.intervalSeconds
        var waited = 0
        while (waited <= code.expiresInSeconds) {
            delay(interval * 1000L)
            waited += interval
            val response = send {
                http.submitForm(TOKEN_URL, parameters {
                    append("grant_type", "urn:ietf:params:oauth:grant-type:device_code")
                    append("client_id", clientId)
                    append("device_code", code.deviceCode)
                })
            }
            val json = parse(response.bodyAsText())
            if (response.status.isSuccess() && json != null) return tokensOf(json)
            when (json?.text("error")) {
                "authorization_pending" -> Unit
                "slow_down" -> interval += 5
                "authorization_declined" -> throw MicrosoftAuthException("已在浏览器中拒绝登录", true)
                "expired_token", "bad_verification_code" ->
                    throw MicrosoftAuthException("验证码已过期，请重新登录", true)
                else -> throw oauthError(json, response.status.value)
            }
        }
        throw MicrosoftAuthException("等待超时，验证码已过期，请重新登录", true)
    }

    /** 使用刷新令牌换取新的微软令牌。 */
    suspend fun refresh(refreshToken: String): MicrosoftTokens {
        val response = send {
            http.submitForm(TOKEN_URL, parameters {
                append("grant_type", "refresh_token")
                append("client_id", clientId)
                append("refresh_token", refreshToken)
                append("scope", SCOPE)
            })
        }
        val json = parse(response.bodyAsText())
        if (!response.status.isSuccess() || json == null) throw oauthError(json, response.status.value)
        return tokensOf(json, fallbackRefresh = refreshToken)
    }

    /** 微软令牌 → Xbox → XSTS → Minecraft 令牌，并读取角色。 */
    suspend fun loginMinecraft(microsoftAccessToken: String): MinecraftLogin {
        val xbl = postJson(XBL_URL, buildJsonObject {
            putJsonObject("Properties") {
                put("AuthMethod", "RPS")
                put("SiteName", "user.auth.xboxlive.com")
                put("RpsTicket", "d=$microsoftAccessToken")
            }
            put("RelyingParty", "http://auth.xboxlive.com")
            put("TokenType", "JWT")
        }, "Xbox Live 登录")
        val xblToken = xbl.text("Token") ?: throw MicrosoftAuthException("Xbox Live 返回的内容缺少令牌")

        val xsts = postJson(XSTS_URL, buildJsonObject {
            putJsonObject("Properties") {
                put("SandboxId", "RETAIL")
                put("UserTokens", buildJsonArray { add(JsonPrimitive(xblToken)) })
            }
            put("RelyingParty", "rp://api.minecraftservices.com/")
            put("TokenType", "JWT")
        }, "Xbox 授权")
        val xstsToken = xsts.text("Token") ?: throw MicrosoftAuthException("Xbox 授权返回的内容缺少令牌")
        val userHash = ((xsts["DisplayClaims"] as? JsonObject)?.get("xui") as? JsonArray)
            ?.firstOrNull()?.let { it as? JsonObject }?.text("uhs")
            ?: throw MicrosoftAuthException("Xbox 授权返回的内容缺少 uhs")

        val mc = postJson(MC_LOGIN_URL, buildJsonObject {
            put("identityToken", "XBL3.0 x=$userHash;$xstsToken")
        }, "Minecraft 登录")
        val mcToken = mc.text("access_token") ?: throw MicrosoftAuthException("Minecraft 服务返回的内容缺少令牌")
        val expires = mc.int("expires_in") ?: 86400

        val profileResponse = send {
            http.get(MC_PROFILE_URL) { header(HttpHeaders.Authorization, "Bearer $mcToken") }
        }
        if (profileResponse.status.value == 404) {
            throw MicrosoftAuthException("该微软账户没有购买 Minecraft Java 版，无法登录", true)
        }
        val profile = parse(profileResponse.bodyAsText())
        if (!profileResponse.status.isSuccess() || profile == null) {
            throw MicrosoftAuthException("读取 Minecraft 角色失败（HTTP ${profileResponse.status.value}）")
        }
        val skins = profile["skins"] as? JsonArray
        val activeSkin = skins?.filterIsInstance<JsonObject>()
            ?.let { list -> list.firstOrNull { it.text("state") == "ACTIVE" } ?: list.firstOrNull() }
        return MinecraftLogin(
            accessToken = mcToken,
            expiresInSeconds = expires,
            profileId = profile.text("id") ?: throw MicrosoftAuthException("角色信息缺少 id"),
            profileName = profile.text("name") ?: throw MicrosoftAuthException("角色信息缺少 name"),
            skinUrl = activeSkin?.text("url"),
        )
    }

    // ---------- 内部 ----------

    private suspend fun postJson(url: String, body: JsonObject, step: String): JsonObject {
        val response = send {
            http.post(url) {
                contentType(ContentType.Application.Json)
                header(HttpHeaders.Accept, "application/json")
                setBody(body.toString())
            }
        }
        val text = response.bodyAsText()
        val json = parse(text)
        if (response.status.isSuccess() && json != null) return json
        throw MicrosoftAuthException(explain(step, response.status.value, json), rejected = response.status.value in 400..499 && response.status.value != 429)
    }

    private fun explain(step: String, http: Int, json: JsonObject?): String {
        val xerr = json?.get("XErr")?.let { (it as? JsonPrimitive)?.contentOrNull }?.toLongOrNull()
        val reason = when (xerr) {
            2148916233L -> "该微软账户尚未创建 Xbox 账户，请先前往 xbox.com 创建（免费）"
            2148916235L -> "Xbox 服务在当前所在地区不可用"
            2148916236L, 2148916237L -> "该账户需先完成成人身份验证"
            2148916238L -> "该账户为未成年账户，需由家长在家庭组中授权后方可登录"
            else -> null
        }
        if (reason != null) return reason
        if (step == "Minecraft 登录" && http == 403) {
            return "Minecraft 服务拒绝了该应用（HTTP 403）。新注册的 Azure 应用需先向 Mojang 申请白名单，申请入口：https://aka.ms/AppRegInfo"
        }
        return "$step 失败（HTTP $http）"
    }

    private fun tokensOf(json: JsonObject, fallbackRefresh: String? = null) = MicrosoftTokens(
        accessToken = json.text("access_token") ?: throw MicrosoftAuthException("微软返回的内容缺少 access_token"),
        refreshToken = json.text("refresh_token") ?: fallbackRefresh
            ?: throw MicrosoftAuthException("微软没有返回刷新令牌"),
    )

    private fun oauthError(json: JsonObject?, http: Int): MicrosoftAuthException {
        val code = json?.text("error")
        val description = json?.text("error_description")?.substringBefore('\r')?.substringBefore('\n')
        val hint = when {
            description?.contains("AADSTS70002") == true || description?.contains("AADSTS7000218") == true ->
                "应用未开启“公共客户端流”：请在 Azure 应用的“身份验证”中将“允许公共客户端流”设为“是”"
            description?.contains("AADSTS700016") == true -> "找不到该应用 ID，请检查 client-id"
            description?.contains("AADSTS50020") == true || description?.contains("AADSTS500200") == true ->
                "应用不支持个人微软账户：请在 Azure 中将“支持的帐户类型”修改为包含个人 Microsoft 帐户"
            else -> null
        }
        val rejected = http in 400..499 && http != 429
        return MicrosoftAuthException(hint ?: description ?: code ?: "微软服务器返回 HTTP $http", rejected)
    }

    private suspend fun send(block: suspend () -> HttpResponse): HttpResponse =
        try {
            block()
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            throw MicrosoftAuthException(com.WCL.launcher.core.net.describeNetworkFailure("微软服务", e))
        }

    private fun parse(text: String): JsonObject? =
        runCatching { Json.parseToJsonElement(text) as? JsonObject }.getOrNull()

    private fun JsonObject.text(key: String): String? =
        (this[key] as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotBlank() }

    private fun JsonObject.int(key: String): Int? = (this[key] as? JsonPrimitive)?.intOrNull

    companion object {
        const val SCOPE = "XboxLive.signin offline_access"
        private const val DEVICE_CODE_URL = "https://login.microsoftonline.com/consumers/oauth2/v2.0/devicecode"
        private const val TOKEN_URL = "https://login.microsoftonline.com/consumers/oauth2/v2.0/token"
        private const val XBL_URL = "https://user.auth.xboxlive.com/user/authenticate"
        private const val XSTS_URL = "https://xsts.auth.xboxlive.com/xsts/authorize"
        private const val MC_LOGIN_URL = "https://api.minecraftservices.com/authentication/login_with_xbox"
        private const val MC_PROFILE_URL = "https://api.minecraftservices.com/minecraft/profile"
    }
}
