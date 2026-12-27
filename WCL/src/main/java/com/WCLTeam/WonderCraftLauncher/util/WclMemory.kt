package com.WCLTeam.WonderCraftLauncher.util

import android.app.ActivityManager
import android.content.Context

/**
 * 壳侧内存估算：读取 ActivityManager。最小实现，不移植上游 MemoryUtils。
 */
object WclMemory {
    fun getTotalDeviceMemoryMb(context: Context): Int {
        val am = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
            ?: return 0
        val info = ActivityManager.MemoryInfo()
        am.getMemoryInfo(info)
        return (info.totalMem / (1024L * 1024L)).toInt().coerceAtLeast(0)
    }

    fun findBestRamAllocationMb(context: Context): Int {
        val total = getTotalDeviceMemoryMb(context)
        if (total <= 0) return 1024
        val suggest = (total * 0.4).toInt()
        return suggest.coerceIn(512, minOf(4096, (total * 0.7).toInt().coerceAtLeast(512)))
    }
}
