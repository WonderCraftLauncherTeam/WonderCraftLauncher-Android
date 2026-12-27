package com.WCLTeam.WonderCraftLauncher.game

import android.content.Context
import java.io.File

/**
 * WCL 运行时落点：内置 JRE / JNA / LWJGL / caciocavallo 解压至 filesDir/runtime。
 * 路径自行维护，路径与文案均由 WCL 提供。
 */
object WclRuntimePaths {
    const val DEFAULT_LWJGL_VERSION = "3.3.3"

    fun runtimeDir(context: Context): File = File(context.filesDir, "runtime")

    fun javaRoot(context: Context): File = File(runtimeDir(context), "java")

    fun javaHome(context: Context, jreId: String): File = File(javaRoot(context), jreId)

    fun javaExecutable(javaHome: File): File = WclJreSupport.javaExecutable(javaHome)

    fun javaHomeOfExecutable(javaPath: String): File = WclJreSupport.javaHomeOfExecutable(javaPath)

    fun jnaDir(context: Context): File = File(runtimeDir(context), "jna")

    fun lwjglDir(context: Context): File = File(runtimeDir(context), "lwjgl")

    fun cacio8Dir(context: Context): File = File(runtimeDir(context), "caciocavallo")

    fun cacio17Dir(context: Context): File = File(runtimeDir(context), "caciocavallo17")
}
