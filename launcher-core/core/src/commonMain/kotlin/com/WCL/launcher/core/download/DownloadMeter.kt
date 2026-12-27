package com.WCL.launcher.core.download

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update

/** 自进程启动以来已下载的总字节数，界面按差值计算速度。 */
object DownloadMeter {
    private val total = MutableStateFlow(0L)

    val bytes: Long get() = total.value

    fun add(count: Int) = total.update { it + count }
}
