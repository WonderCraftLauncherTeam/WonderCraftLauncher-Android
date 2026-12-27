package com.WCL.launcher.core

import com.WCL.launcher.core.diagnostics.LogRedactor
import com.WCL.launcher.core.launch.JoinServer
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull

class SettingsSupportTest {
    @Test
    fun parsesServerAddress() {
        assertEquals("mc.example.com" to 25565, JoinServer.parse(" mc.example.com "))
        assertEquals("1.2.3.4" to 1234, JoinServer.parse("1.2.3.4：1234"))
        assertEquals("::1" to 25566, JoinServer.parse("[::1]:25566"))
        assertEquals("fe80::1" to 25565, JoinServer.parse("fe80::1"))
        assertNull(JoinServer.parse(""))
        assertNull(JoinServer.parse("host:abc"))
        assertNull(JoinServer.parse("host:70000"))
        assertNull(JoinServer.parse("a b"))
    }

    @Test
    fun redactsTokens() {
        val secret = "0123456789abcdefSECRET"
        val log = listOf(
            "args: --username a --accessToken SECRETVALUE1 --version 1",
            "[--accessToken, SECRETVALUE2]",
            "{\"accessToken\": \"SECRETVALUE3\"}",
            "Authorization: Bearer SECRETVALUE4",
            "Session ID is token:SECRETVALUE5:uuid",
            "jwt eyJhbGci.eyJzdWIi.SECRETVALUE6",
            "plain $secret here",
        ).joinToString("\n")
        val out = LogRedactor.redact(log, listOf(secret))
        assertFalse(out.contains("SECRET"), out)
        assertEquals("--version 1", out.lines().first().substringAfter("<redacted> "))
    }
}
