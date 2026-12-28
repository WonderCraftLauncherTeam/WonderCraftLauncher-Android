package com.WCL.launcher.core

import com.WCL.launcher.core.net.describeNetworkFailure
import java.security.cert.CertPathValidatorException
import javax.net.ssl.SSLHandshakeException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class NetworkErrorsTest {
    @Test
    fun certificate_failure_gives_actionable_message() {
        val e = SSLHandshakeException("x").apply {
            initCause(CertPathValidatorException("Trust anchor for certification path not found."))
        }
        val msg = describeNetworkFailure("微软服务", e)
        assertTrue(msg.contains("无法验证微软服务的安全证书"), msg)
        assertTrue(msg.contains("日期与时间"), msg)
        assertTrue(msg.contains("代理"), msg)
        assertFalse(msg.startsWith("连接微软服务失败：java"), msg)
    }

    @Test
    fun other_failures_are_classified() {
        assertTrue(describeNetworkFailure("微软服务", UnknownHostException("a.b")).contains("域名"))
        assertTrue(describeNetworkFailure("微软服务", SocketTimeoutException("timeout")).contains("超时"))
        assertTrue(describeNetworkFailure("微软服务", RuntimeException("boom")).contains("检查网络连接"))
    }
}
