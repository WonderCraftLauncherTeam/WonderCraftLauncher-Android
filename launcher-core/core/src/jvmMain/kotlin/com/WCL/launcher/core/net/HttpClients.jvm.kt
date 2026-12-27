package com.WCL.launcher.core.net

import io.ktor.client.HttpClient
import io.ktor.client.engine.cio.CIO

actual fun createLauncherHttpClient(): HttpClient = HttpClient(CIO) {
    installLauncherHttpDefaults()
}
