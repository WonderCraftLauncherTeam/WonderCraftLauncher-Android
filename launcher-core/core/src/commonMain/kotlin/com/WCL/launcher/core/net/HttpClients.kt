package com.WCL.launcher.core.net

import io.ktor.client.HttpClient
import io.ktor.client.HttpClientConfig
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.plugins.UserAgent

/**
 * 平台 HTTP 客户端，由调用方负责调用 close。
 *
 * Android 使用 OkHttp（使用系统 TLS 与证书库，并遵循系统代理设置）；
 * JVM 桌面端仍使用 CIO。请勿在 Android 上使用 CIO：其自带的 TLS 栈
 * 经常导致 piston-meta 与 bmclapi2 的 HTTPS 请求均失败。
 */
expect fun createLauncherHttpClient(): HttpClient

internal const val LAUNCHER_USER_AGENT = "WonderCraftLauncher/a1.0.0"

internal fun HttpClientConfig<*>.installLauncherHttpDefaults() {
    expectSuccess = false
    install(HttpTimeout) {
        // 不设置整个请求的总时长：在慢速网络下下载 JRE、整合包等大文件，耗时可能超过任何固定值。
        // 仅限制建立连接的时长与数据接收的空闲时长。
        connectTimeoutMillis = 30_000
        socketTimeoutMillis = 60_000
    }
    install(UserAgent) {
        agent = LAUNCHER_USER_AGENT
    }
}
