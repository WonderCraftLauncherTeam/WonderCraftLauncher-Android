package com.WCL.launcher.core

import com.WCL.launcher.core.auth.MicrosoftAuth
import com.WCL.launcher.core.auth.MicrosoftAuthException
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.engine.mock.toByteArray
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue

class MicrosoftAuthTest {
    private val json = headersOf("Content-Type", "application/json")

    private fun auth(handle: suspend (url: String, body: String) -> Pair<HttpStatusCode, String>) = MicrosoftAuth(
        HttpClient(MockEngine { request ->
            val (status, body) = handle(request.url.toString(), String(request.body.toByteArray()))
            respond(body, status, json)
        }),
        "test-client-id",
    )

    private val deviceBody = """{"user_code":"ABCD1234","device_code":"dev","verification_uri":"https://www.microsoft.com/link","expires_in":900,"interval":1}"""

    @Test
    fun deviceCodeIsParsedAndSendsClientId() = runBlocking {
        var sent = ""
        val code = auth { _, body -> sent = body; HttpStatusCode.OK to deviceBody }.requestDeviceCode()
        assertEquals("ABCD1234", code.userCode)
        assertEquals("dev", code.deviceCode)
        assertTrue("client_id=test-client-id" in sent, sent)
        assertTrue("XboxLive.signin" in sent, sent)
    }

    @Test
    fun publicClientDisabledGivesActionableMessage() = runBlocking {
        val e = assertFailsWith<MicrosoftAuthException> {
            auth { _, _ -> HttpStatusCode.BadRequest to """{"error":"invalid_client","error_description":"AADSTS70002: The provided client is not supported"}""" }
                .requestDeviceCode()
        }
        assertTrue("公共客户端流" in e.message!!, e.message)
    }

    @Test
    fun pollWaitsThroughPendingThenReturnsTokens() = runBlocking {
        var calls = 0
        val api = auth { _, _ ->
            calls++
            if (calls < 2) HttpStatusCode.BadRequest to """{"error":"authorization_pending"}"""
            else HttpStatusCode.OK to """{"access_token":"ms-access","refresh_token":"ms-refresh","expires_in":3600}"""
        }
        val tokens = api.pollToken(auth { _, _ -> HttpStatusCode.OK to deviceBody }.requestDeviceCode())
        assertEquals("ms-access", tokens.accessToken)
        assertEquals("ms-refresh", tokens.refreshToken)
        assertEquals(2, calls)
    }

    @Test
    fun declinedIsRejected() = runBlocking {
        val code = auth { _, _ -> HttpStatusCode.OK to deviceBody }.requestDeviceCode()
        val e = assertFailsWith<MicrosoftAuthException> {
            auth { _, _ -> HttpStatusCode.BadRequest to """{"error":"authorization_declined"}""" }.pollToken(code)
        }
        assertTrue(e.rejected)
    }

    @Test
    fun refreshKeepsOldRefreshTokenWhenServerOmitsIt() = runBlocking {
        val t = auth { _, _ -> HttpStatusCode.OK to """{"access_token":"new","expires_in":3600}""" }.refresh("old-refresh")
        assertEquals("new", t.accessToken)
        assertEquals("old-refresh", t.refreshToken)
    }

    @Test
    fun invalidRefreshTokenIsRejected() = runBlocking {
        val e = assertFailsWith<MicrosoftAuthException> {
            auth { _, _ -> HttpStatusCode.BadRequest to """{"error":"invalid_grant","error_description":"AADSTS70000: expired"}""" }.refresh("x")
        }
        assertTrue(e.rejected)
    }

    private fun happyPath(url: String, body: String): Pair<HttpStatusCode, String> = when {
        url.contains("user.auth.xboxlive.com") -> {
            assertTrue("\"RpsTicket\":\"d=ms-access\"" in body, body)
            HttpStatusCode.OK to """{"Token":"xbl","DisplayClaims":{"xui":[{"uhs":"hash"}]}}"""
        }
        url.contains("xsts.auth.xboxlive.com") -> {
            assertTrue("\"xbl\"" in body, body)
            HttpStatusCode.OK to """{"Token":"xsts","DisplayClaims":{"xui":[{"uhs":"hash"}]}}"""
        }
        url.endsWith("login_with_xbox") -> {
            assertTrue("XBL3.0 x=hash;xsts" in body, body)
            HttpStatusCode.OK to """{"access_token":"mc-token","expires_in":86400}"""
        }
        url.endsWith("/minecraft/profile") ->
            HttpStatusCode.OK to """{"id":"abc123","name":"Steve","skins":[{"state":"INACTIVE","url":"https://x/old.png"},{"state":"ACTIVE","url":"https://x/skin.png"}]}"""
        else -> error("unexpected $url")
    }

    @Test
    fun fullChainReturnsProfile() = runBlocking {
        val login = auth(::happyPath).loginMinecraft("ms-access")
        assertEquals("mc-token", login.accessToken)
        assertEquals("abc123", login.profileId)
        assertEquals("Steve", login.profileName)
        assertEquals("https://x/skin.png", login.skinUrl)
        assertTrue("mc-token" !in login.toString())
    }

    @Test
    fun accountWithoutGameIsRejected() = runBlocking {
        val e = assertFailsWith<MicrosoftAuthException> {
            auth { url, body ->
                if (url.endsWith("/minecraft/profile")) HttpStatusCode.NotFound to """{"error":"NOT_FOUND"}""" else happyPath(url, body)
            }.loginMinecraft("ms-access")
        }
        assertTrue("没有购买" in e.message!!)
        assertTrue(e.rejected)
    }

    @Test
    fun xboxChildAccountExplained() = runBlocking {
        val e = assertFailsWith<MicrosoftAuthException> {
            auth { url, body ->
                if (url.contains("xsts")) HttpStatusCode.Unauthorized to """{"XErr":2148916238}""" else happyPath(url, body)
            }.loginMinecraft("ms-access")
        }
        assertTrue("家长" in e.message!!)
    }

    @Test
    fun unapprovedAppGetsApplicationHint() = runBlocking {
        val e = assertFailsWith<MicrosoftAuthException> {
            auth { url, body ->
                if (url.endsWith("login_with_xbox")) HttpStatusCode.Forbidden to """{"path":"/authentication/login_with_xbox"}""" else happyPath(url, body)
            }.loginMinecraft("ms-access")
        }
        assertTrue("aka.ms/AppRegInfo" in e.message!!)
    }

    @Test
    fun skinMayBeMissing() = runBlocking {
        val login = auth { url, body ->
            if (url.endsWith("/minecraft/profile")) HttpStatusCode.OK to """{"id":"1","name":"N","skins":[]}""" else happyPath(url, body)
        }.loginMinecraft("ms-access")
        assertNull(login.skinUrl)
    }
}
