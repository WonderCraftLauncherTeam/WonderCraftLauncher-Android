package com.WCL.launcher.core

import com.WCL.launcher.core.auth.AuthlibInjector
import com.WCL.launcher.core.auth.Yggdrasil
import com.WCL.launcher.core.auth.YggdrasilException
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class YggdrasilTest {
    private fun client(handle: (String) -> Pair<HttpStatusCode, String>) = Yggdrasil(
        HttpClient(MockEngine { request ->
            val url = request.url.toString()
            if (url == "https://skin.example") {
                respond("<html>", headers = headersOf("X-Authlib-Injector-API-Location", "/api/yggdrasil/"))
            } else {
                val (status, body) = handle(url)
                respond(body, status)
            }
        }),
    )

    @Test
    fun followsApiLocationIndication() = runBlocking {
        val server = client { HttpStatusCode.OK to """{"meta":{"serverName":"测试站"}}""" }.locate("skin.example/")
        assertEquals("https://skin.example/api/yggdrasil", server.apiRoot)
        assertEquals("测试站", server.name)
    }

    @Test
    fun rejectsPlainHttpExceptLoopback() {
        assertFailsWith<YggdrasilException> { Yggdrasil.normalizeUrl("http://skin.example") }
        assertEquals("http://127.0.0.1:8787/api", Yggdrasil.normalizeUrl("http://127.0.0.1:8787/api/"))
    }

    @Test
    fun readsProfilesAndErrors() = runBlocking {
        val api = client { url ->
            when {
                url.endsWith("/authenticate") -> HttpStatusCode.OK to
                    """{"accessToken":"a","clientToken":"c","availableProfiles":[{"id":"1","name":"A"},{"id":"2","name":"B"}]}"""
                url.endsWith("/validate") -> HttpStatusCode.Forbidden to """{"errorMessage":"Invalid token."}"""
                else -> HttpStatusCode.TooManyRequests to ""
            }
        }
        val tokens = api.authenticate("https://s", "u", "p", "c")
        assertNull(tokens.selected)
        assertEquals(listOf("A", "B"), tokens.available.map { it.name })
        assertFalse(api.validate("https://s", "a", "c"))
        val limited = assertFailsWith<YggdrasilException> { api.refresh("https://s", "a", "c") }
        assertFalse(limited.rejected)
    }

    @Test
    fun buildsAgentArguments() {
        val args = AuthlibInjector.jvmArgs("/data/a.jar", "https://s/api", "{}")
        assertTrue(args[0] == "-javaagent:/data/a.jar=https://s/api")
        assertEquals("-Dauthlibinjector.yggdrasil.prefetched=e30=", args[1])
    }
}
