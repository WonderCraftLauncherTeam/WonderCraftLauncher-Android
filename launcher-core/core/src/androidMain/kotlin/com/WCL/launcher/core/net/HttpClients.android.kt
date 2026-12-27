package com.WCL.launcher.core.net

import io.ktor.client.HttpClient
import io.ktor.client.engine.okhttp.OkHttp
import java.util.concurrent.TimeUnit
import okhttp3.ConnectionPool
import okhttp3.Dispatcher

actual fun createLauncherHttpClient(): HttpClient = HttpClient(OkHttp) {
    installLauncherHttpDefaults()
    engine {
        config {
            followRedirects(true)
            followSslRedirects(true)
            // OkHttp 默认对同一台服务器仅允许 5 个并发请求，数千个小资源文件会持续排队
            dispatcher(
                Dispatcher().apply {
                    maxRequests = 64
                    maxRequestsPerHost = 64
                },
            )
            connectionPool(ConnectionPool(32, 5, TimeUnit.MINUTES))
        }
    }
}
