package com.WCLTeam.WonderCraftLauncher.game

import java.io.File

/**
 * 将按桌面版本 JSON 生成的参数表调整为可在安卓上运行的形式：
 * 替换桌面版 LWJGL，并补充安卓所需的系统属性。
 * 不依赖 Android SDK，便于夹具验证。
 */
object WclAndroidArgs {
    data class Device(
        /** 解压后的安卓版 LWJGL 根目录，其下按版本划分子目录。 */
        val lwjglRoot: File,
        /** 解压后的 JNA 根目录：<版本>/natives/<abi>/libjnidispatch.so */
        val jnaRoot: File,
        val abi: String,
        val tmpDir: File,
        val windowWidth: Int,
        val windowHeight: Int,
        val osVersion: String,
        /** 当前渲染器的 OpenGL 库文件名。 */
        val openGlLib: String,
        /** Apple 芯片上的安卓模拟器会错误报告支持 SVE 指令，Java 17+ 采信后会触发 SIGILL。 */
        val emulator: Boolean = false,
        /** 游戏会创建 AWT 窗口时（远古版与 1.5.2 及更早版本），Caciocavallo 的 jar 列表；为空表示使用无头模式。 */
        val cacioJars: List<File> = emptyList(),
    )

    private val LWJGL_VERSION = Regex("/org/lwjgl/lwjgl/(\\d+)\\.(\\d+)[^/]*/")
    /** 仅取数字部分：Mojang 的版本号可能带后缀，如 `5.19.1-mojang`。 */
    private val JNA_VERSION = Regex("/net/java/dev/jna/jna/(\\d+(?:\\.\\d+)*)[^/]*/")

    /** 版本 JSON 中这些目录指向桌面 natives（位于外部存储，无法加载 .so），需替换为应用缓存目录。 */
    private val SCRATCH_PROPERTIES = listOf(
        "-Djna.tmpdir=",
        "-Dorg.lwjgl.system.SharedLibraryExtractPath=",
        "-Dio.netty.native.workdir=",
    )

    /** 按版本依赖选择安卓版 LWJGL：3.4 及以上使用 3.4.1，其余（含使用 LWJGL2 的旧版本）使用 3.3.3。 */
    fun lwjglVersion(classpath: List<String>): String {
        for (entry in classpath) {
            val match = LWJGL_VERSION.find(normalize(entry)) ?: continue
            val (major, minor) = match.destructured
            if (major.toInt() == 3 && minor.toInt() >= 4) return "3.4.1"
        }
        return "3.3.3"
    }

    fun usesLwjgl2(classpath: List<String>): Boolean =
        classpath.any { normalize(it).contains("/org/lwjgl/lwjgl/lwjgl/2.") }

    /**
     * 为创建 AWT 窗口的老版本提供 AWT 的软件实现（Caciocavallo）。
     * 窗口内容不会显示；游戏画面仍由 LWJGL 兼容层输出到启动器的画面。
     */
    fun awtArgs(device: Device): List<String> = listOf(
        "-Djava.awt.headless=false",
        "-Dcacio.managed.screensize=${device.windowWidth}x${device.windowHeight}",
        "-Dcacio.font.fontmanager=sun.awt.X11FontManager",
        "-Dcacio.font.fontscaler=sun.font.FreetypeFontScaler",
        "-Dswing.defaultlaf=javax.swing.plaf.metal.MetalLookAndFeel",
        "-Dawt.toolkit=net.java.openjdk.cacio.ctc.CTCToolkit",
        "-Djava.awt.graphicsenv=net.java.openjdk.cacio.ctc.CTCGraphicsEnvironment",
        "-Xbootclasspath/a:" + device.cacioJars.joinToString(File.pathSeparator) { it.absolutePath },
    )

    /** 移除 Mojang 的桌面 LWJGL，替换为 [jarDir] 中的安卓版。 */
    fun rewriteClasspath(classpath: List<String>, jarDir: File): List<String> {
        val legacy = usesLwjgl2(classpath)
        val android = jarDir.listFiles { file -> file.isFile && file.name.endsWith(".jar") }
            .orEmpty()
            // lwjglx 是面向 LWJGL2 版本的兼容层，新版本引入它会覆盖 LWJGL3 的同名类
            .filter { legacy || it.name != LWJGLX_JAR }
            .sortedWith(compareBy<File> { it.name != LWJGLX_JAR }.thenBy { it.name })
            .map { it.absolutePath }
        require(android.isNotEmpty()) { "缺少安卓版 LWJGL：${jarDir.absolutePath}" }
        return android + classpath.filterNot { normalize(it).contains("/org/lwjgl/") }
    }

    /**
     * @param args [WclLaunchArgs.rebase] 的结果，第 0 项是 java 可执行文件
     * @param classpath 版本原始类路径，用于判断 LWJGL 和 JNA 版本
     */
    fun adapt(args: List<String>, classpath: List<String>, device: Device): List<String> {
        require(args.isNotEmpty()) { "参数表为空" }
        val version = lwjglVersion(classpath)
        val jarDir = File(device.lwjglRoot, version)
        val nativesDir = File(jarDir, "natives/${device.abi}")

        val rest = args.drop(1).toMutableList()
        var index = 0
        while (index < rest.size - 1) {
            if (rest[index] == "-cp" || rest[index] == "-classpath") {
                val entries = rest[index + 1].split(File.pathSeparator).filter { it.isNotBlank() }
                rest[index + 1] = rewriteClasspath(entries, jarDir).joinToString(File.pathSeparator)
                break
            }
            index++
        }
        for (i in rest.indices) {
            val property = SCRATCH_PROPERTIES.firstOrNull { rest[i].startsWith(it) } ?: continue
            rest[i] = property + device.tmpDir.absolutePath
        }

        // 置于最前：版本 JSON 和用户自定义参数在其后，同名时以后者为准
        val defaults = mutableListOf(
            "-Dos.name=Linux",
            "-Dos.version=Android-${device.osVersion}",
            "-Djava.io.tmpdir=${device.tmpDir.absolutePath}",
            "-Dorg.lwjgl.opengl.libname=${device.openGlLib}",
            "-Dorg.lwjgl.vulkan.libname=libvulkan.so",
            // 打包文件的名称与 LWJGL 默认查找的 libspirv-cross.so 不一致
            "-Dorg.lwjgl.spvc.libname=spirv-cross-c-shared",
            "-Dorg.lwjgl.sdl.libname=libSDL3.so",
            // 自带的 shaderc 未导出 SPIRV-Tools 中模糊测试、版本字符串等游戏不会用到的函数，
            // 若不关闭检查，LWJGL 初始化时整个模块会报错
            "-Dorg.lwjgl.util.NoFunctionChecks=${classpath.any { "/org/lwjgl/lwjgl-sdl/" in it }}",
            "-Dorg.lwjgl.freetype.libname=${File(nativesDir, "libfreetype.so").absolutePath}",
            "-Dglfwstub.windowWidth=${device.windowWidth}",
            "-Dglfwstub.windowHeight=${device.windowHeight}",
            "-Dglfwstub.initEgl=false",
            "-Dfml.earlyprogresswindow=false",
        )
        if (device.emulator && device.abi == "arm64-v8a") {
            // Java 8 不支持该选项，需先允许忽略
            defaults += "-XX:+IgnoreUnrecognizedVMOptions"
            defaults += "-XX:UseSVE=0"
        }
        if (device.cacioJars.isNotEmpty()) defaults += awtArgs(device)
        val jna = classpath.firstNotNullOfOrNull { JNA_VERSION.find(normalize(it))?.groupValues?.get(1) }
        if (jna != null) {
            val dir = File(device.jnaRoot, "$jna/natives/${device.abi}")
            if (dir.isDirectory) defaults += "-Djna.boot.library.path=${dir.absolutePath}"
        }
        return listOf(args.first()) + defaults + rest
    }

    private const val LWJGLX_JAR = "lwjgl-lwjglx.jar"

    private fun normalize(path: String): String = path.replace('\\', '/')
}
