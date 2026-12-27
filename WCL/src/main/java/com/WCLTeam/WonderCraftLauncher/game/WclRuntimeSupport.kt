package com.WCLTeam.WonderCraftLauncher.game

import android.content.Context
import java.io.File

/**
 * 内置 JRE 与 WclRendererCatalog 的 gl4es / mobileglues / zink 探测。
 */
object WclRuntimeSupport {
    val BUNDLED_JRE_IDS = listOf("jre8", "jre17", "jre21", "jre25")

    val RENDERER_LIB_CANDIDATES: Map<String, List<String>> = mapOf(
        "gl4es" to listOf("gl4es_114", "gl4es", "ng_gl4es"),
        "mobileglues" to listOf("mobileglues", "MobileGlues"),
        "zink" to listOf("kopper", "zink", "vulkan_freedreno"),
    )

    fun bundledJrePresent(context: Context): Boolean {
        val names = context.assets.list("app_runtime/java") ?: emptyArray()
        if (names.any { it in BUNDLED_JRE_IDS }) return true
        val extracted = File(context.filesDir, "runtime/java")
        return BUNDLED_JRE_IDS.any { File(extracted, it).exists() }
    }

    fun javaAvailable(context: Context, javaPath: String?): Boolean {
        if (!javaPath.isNullOrBlank()) {
            val file = File(javaPath)
            if (file.isFile) return true
            val exe = WclJreSupport.javaExecutable(file)
            if (exe.isFile) return true
        }
        // 解压后再预检；仅有 assets 不能视为 javaPath 已指向可执行文件
        val extracted = File(context.filesDir, "runtime/java")
        return BUNDLED_JRE_IDS.any { WclJreSupport.javaExecutable(File(extracted, it)).isFile }
    }

    fun rendererLibAvailable(context: Context, rendererId: String?): Boolean {
        if (rendererId.isNullOrBlank()) return false
        if (WclRendererPlugins.isPluginId(rendererId)) {
            val plugin = WclRendererPlugins.find(context, rendererId) ?: return false
            return plugin.glPath.isEmpty() || File(plugin.glPath).isFile || File(plugin.eglPath).isFile
        }
        val candidates = RENDERER_LIB_CANDIDATES[rendererId] ?: listOf(rendererId)
        val libDir = File(context.applicationInfo.nativeLibraryDir)
        for (name in candidates) {
            if (File(libDir, "lib$name.so").exists()) return true
        }
        return false
    }

    fun androidEnv(context: Context): WclLaunchPreflight.Env = WclLaunchPreflight.Env(
        javaAvailable = { javaAvailable(context, it) },
        rendererLibAvailable = { rendererLibAvailable(context, it) },
        brokenFiles = { classpath -> brokenClasspathFiles(classpath) },
    )

    /** 类路径文件必须存在、非空，jar 还须能打开（被截断的 jar 无法读取目录）。 */
    fun brokenClasspathFiles(classpath: List<String>): List<String> = classpath
        .filter { it.isNotBlank() }
        .filter { path ->
            val f = File(path)
            if (!f.isFile || f.length() == 0L) return@filter true
            if (path.endsWith(".jar") || path.endsWith(".zip")) {
                runCatching { java.util.zip.ZipFile(f).close() }.isFailure
            } else false
        }
        .map { File(it).name }

    fun writeGameLog(gameLogFile: String, lines: List<String>) {
        val file = File(gameLogFile)
        file.parentFile?.mkdirs()
        // 每次启动创建新日志，仅保留上一份；之后原生层向该文件追加游戏输出
        if (file.isFile) file.renameTo(File("$gameLogFile.old"))
        file.writeText(lines.joinToString(separator = "\n", postfix = "\n"))
    }
}

/**
 * WCL 自有执行桥：库与 JNI 衔接层就绪时 [isAvailable] 为 true，并可启动 JVM。
 * 不宣称崩溃问题已修复，也不将尚未完成的进服视为成功。
 */
object WclJvmBridge {
    @Volatile
    private var loaded: Boolean = false

    @Volatile
    private var loadAttempted: Boolean = false

    @Volatile
    var loadError: String? = null
        private set

    @Synchronized
    fun isAvailable(): Boolean {
        if (loaded) return true
        if (loadAttempted) return false
        return tryLoad()
    }

    @Synchronized
    fun tryLoad(): Boolean {
        if (loaded) return true
        loadAttempted = true
        return try {
            System.loadLibrary("wcl")
            System.loadLibrary("pojavexec_awt")
            System.loadLibrary("pojavexec")
            loaded = true
            loadError = null
            true
        } catch (t: Throwable) {
            loadError = t.message
            false
        }
    }

    fun start(
        activity: android.app.Activity,
        plan: com.WCL.launcher.core.launch.LaunchPlan,
        surface: android.view.Surface,
        callback: com.WCLTeam.WonderCraftLauncher.engine.WclBridgeCallback,
    ): com.WCLTeam.WonderCraftLauncher.engine.WclBridge {
        if (!isAvailable()) {
            throw IllegalStateException(WclLaunchMessages.jvmBridgeMissing(plan.gameLogFile))
        }
        val bridge = WclNativeLauncher.prepare(activity, plan)
        WclNativeLauncher.execute(bridge, surface, callback)
        return bridge
    }
}
