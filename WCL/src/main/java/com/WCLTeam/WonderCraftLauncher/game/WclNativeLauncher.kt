package com.WCLTeam.WonderCraftLauncher.game

import com.WCLTeam.WonderCraftLauncher.ui.wireframe.WclShellSettings
import android.content.Context
import android.os.Build
import android.system.Os
import android.util.Log
import com.oracle.dalvik.VMLauncher
import org.lwjgl.glfw.CallbackBridge
import com.WCLTeam.WonderCraftLauncher.engine.WclBridge
import com.WCLTeam.WonderCraftLauncher.engine.WclBridgeCallback
import com.WCLTeam.WonderCraftLauncher.engine.DeviceArch
import com.WCL.launcher.core.launch.LaunchConfig
import com.WCL.launcher.core.launch.LaunchPlan
import java.io.File
import java.io.IOException

/**
 * 将 [LaunchPlan] 交给 pojavexec / JLI_Launch，实际启动 JVM。
 * 自研的最小启动衔接层，JNI 接口类名与原生层保持一致，用户可见日志对 accessToken 打码，文案由 WCL 提供。
 */
object WclNativeLauncher {
    private const val TAG = "WclNativeLauncher"

    fun prepare(context: Context, plan: LaunchPlan): WclBridge {
        WclBridge.bindContext(context)
        val javaHome = WclJreSupport.javaHomeOfExecutable(plan.javaPath.orEmpty())
        val bridge = WclBridge()
        bridge.setLogPath(plan.gameLogFile)
        bridge.setGameDir(plan.workingDir)
        val thread = Thread({
            try {
                setEnv(context, plan, javaHome, bridge)
                setUpJavaRuntime(javaHome, bridge)
                setupGraphicAndSoundEngine(context, plan, bridge)
                bridge.receiveLog("Working directory: ${plan.workingDir}\n")
                bridge.chdir(plan.workingDir)
                launchJvm(context, plan, javaHome, bridge)
            } catch (t: Throwable) {
                Log.e(TAG, "launch failed", t)
                bridge.receiveLog("launch failed: ${t.javaClass.simpleName}: ${t.message}\n")
                bridge.onExit(-1)
            }
        }, "WclGameJvm")
        thread.priority = Thread.MAX_PRIORITY
        bridge.setLaunchThread(thread)
        return bridge
    }

    /** 以无窗口方式运行 Java 程序（加载器安装器）。[args] 不含 java 本身。 */
    fun prepareTool(context: Context, javaHome: File, args: Array<String>, workDir: String, logFile: String): WclBridge {
        WclBridge.bindContext(context)
        val bridge = WclBridge()
        bridge.setLogPath(logFile)
        val thread = Thread({
            try {
                val env = mapOf(
                    "HOME" to workDir,
                    "JAVA_HOME" to javaHome.absolutePath,
                    "TMPDIR" to context.cacheDir.absolutePath,
                    "PATH" to javaHome.absolutePath + "/bin:" + (Os.getenv("PATH") ?: ""),
                )
                env.forEach { (key, value) -> bridge.setenv(key, value) }
                setUpJavaRuntime(javaHome, bridge)
                bridge.chdir(workDir)
                val libraryPath = libraryPath(context, javaHome, null, WclRuntimePaths.DEFAULT_LWJGL_VERSION)
                bridge.setLdLibraryPath(libraryPath)
                bridge.installExitTrap()
                WclBridge.initializeHooks()
                val defaults = mutableListOf(
                    WclRuntimePaths.javaExecutable(javaHome).absolutePath,
                    "-Djava.awt.headless=true",
                    "-Dos.name=Linux",
                    "-Djava.io.tmpdir=${context.cacheDir.absolutePath}",
                    "-Djava.library.path=$libraryPath",
                )
                if (Build.HARDWARE == "ranchu" && DeviceArch.current().abi == "arm64-v8a") {
                    defaults += "-XX:+IgnoreUnrecognizedVMOptions"
                    defaults += "-XX:UseSVE=0"
                }
                bridge.onExit(VMLauncher.launchJVM((defaults + args).toTypedArray()))
            } catch (t: Throwable) {
                Log.e(TAG, "tool launch failed", t)
                bridge.onExit(-1)
            }
        }, "WclToolJvm")
        bridge.setLaunchThread(thread)
        return bridge
    }

    fun execute(bridge: WclBridge, surface: android.view.Surface, callback: WclBridgeCallback) {
        bridge.execute(surface, callback)
    }

    fun isJdk8(javaHome: String): Boolean {
        return File(javaHome, "jre").exists() && File(javaHome, "bin/javac").exists()
    }

    fun javaLibDir(javaHome: String): String {
        val release = readRelease(javaHome)
        var architecture = release["OS_ARCH"]
        if (DeviceArch.parse(architecture) == DeviceArch.X86) {
            architecture = "i386/i486/i586"
        }
        var libDir = "/lib"
        if (architecture != null) {
            for (arch in architecture.split("/")) {
                val file = File(javaHome, "lib/$arch")
                if (file.isDirectory) {
                    libDir = "/lib/$arch"
                }
            }
        }
        return libDir
    }

    private fun jvmLibDir(javaHome: String): String {
        val path = (if (isJdk8(javaHome)) "/jre" else "") + javaLibDir(javaHome)
        val server = File("$javaHome$path/server/libjvm.so")
        return if (server.isFile) "/server" else "/client"
    }

    private fun readRelease(javaHome: String): Map<String, String> {
        val file = File(javaHome, "release")
        if (!file.isFile) return emptyMap()
        val map = LinkedHashMap<String, String>()
        file.bufferedReader().useLines { lines ->
            lines.forEach { line ->
                if ("=" in line) {
                    val key = line.substringBefore("=")
                    val value = line.substringAfter("=").trim().trim('"')
                    map[key] = value
                }
            }
        }
        return map
    }

    private fun libraryPath(context: Context, javaHome: File, rendererId: String?, lwjglVersion: String): String {
        val sb = StringBuilder()
        val split = ":"
        val javaPath = javaHome.absolutePath
        val javaLib = javaLibDir(javaPath)
        val jvm = jvmLibDir(javaPath)
        sb.append(javaPath).append(javaLib).append(split)
        sb.append(javaPath).append(javaLib).append("/jli").append(split)
        if (isJdk8(javaPath)) {
            sb.append(javaPath).append("/jre").append(javaLib).append(jvm).append(split)
            sb.append(javaPath).append("/jre").append(javaLib).append(split)
        } else {
            sb.append(javaPath).append(javaLib).append(jvm).append(split)
        }
        sb.append(WclRuntimePaths.jnaDir(context).absolutePath).append(split)
        val libDirName = if (DeviceArch.is64Bit()) "lib64" else "lib"
        sb.append("/system/").append(libDirName).append(split)
        sb.append("/vendor/").append(libDirName).append(split)
        sb.append("/vendor/").append(libDirName).append("/hw").append(split)
        sb.append("/system_ext/").append(libDirName).append(split)
        val arch = DeviceArch.current().abi
        sb.append(WclRuntimePaths.lwjglDir(context).absolutePath)
            .append("/").append(lwjglVersion).append("/natives/").append(arch).append(split)
        WclRendererPlugins.find(context, rendererId)?.let { sb.append(it.nativeDir).append(split) }
        sb.append(context.applicationInfo.nativeLibraryDir)
        return sb.toString()
    }

    private fun setEnv(context: Context, plan: LaunchPlan, javaHome: File, bridge: WclBridge) {
        val env = LinkedHashMap<String, String>()
        env["HOME"] = plan.logDir
        env["JAVA_HOME"] = javaHome.absolutePath
        env["POJAV_NATIVEDIR"] = context.applicationInfo.nativeLibraryDir
        env["WCL_NATIVEDIR"] = context.applicationInfo.nativeLibraryDir
        env["TMPDIR"] = context.cacheDir.absolutePath
        env["PATH"] = javaHome.absolutePath + "/bin:" + (Os.getenv("PATH") ?: "")
        // 不设置 LD_LIBRARY_PATH 环境变量：JLI_Launch 发现其中包含 libjvm 时会重新 exec bin/java，
        // 而安卓禁止执行应用数据目录中的程序。搜索路径改由 setLdLibraryPath 设置给动态链接器。
        env["FORCE_VSYNC"] = "false"
        env["ALSOFT_DRIVERS"] = "opensl"
        addRendererEnv(context, plan.rendererId, env)
        env["DALVIK_JAVAVM"] = WclBridge.getJavaVMPointer().toString()
        env["DALVIK_APPLICATION"] = WclBridge.pinGlobalRef(context.applicationContext)
        // 用户设置的置于最后，可覆盖上述默认值
        env.putAll(WclShellSettings.envVars(context))
        for ((key, value) in env) {
            // 不将整表输出到用户可见处；token 也不会出现在 env 中
            bridge.setenv(key, value)
            Log.i(TAG, "Env: $key=$value")
        }
    }

    private fun addRendererEnv(context: Context, rendererId: String?, env: MutableMap<String, String>) {
        val nativeDir = context.applicationInfo.nativeLibraryDir
        val plugin = WclRendererPlugins.find(context, rendererId)
        if (plugin != null) {
            addPluginEnv(context, plugin, env)
            return
        }
        when (rendererId) {
            "gl4es" -> {
                env["LIBGL_ES"] = "2"
                env["LIBGL_MIPMAP"] = "3"
                env["LIBGL_NORMALIZE"] = "1"
                env["LIBGL_NOINTOVLHACK"] = "1"
                env["LIBGL_NOERROR"] = "1"
                env["POJAV_RENDERER"] = "opengles2"
                env["POJAVEXEC_EGL"] = "libEGL.so"
                putIfFile(env, "SDL_OPENGL_LIBRARY", File(nativeDir, "libgl4es_114.so"))
            }
            "mobileglues" -> {
                env["POJAV_RENDERER"] = "opengles3_mobileglues"
                env["LIBGL_ES"] = "3"
                env["LIBGL_EGL"] = "libmobileglues.so"
                env["POJAVEXEC_EGL"] = "libmobileglues.so"
                val mgDir = File(context.filesDir, "mobileglues")
                mgDir.mkdirs()
                env["MG_DIR_PATH"] = mgDir.absolutePath
                putIfFile(env, "SDL_EGL_LIBRARY", File(nativeDir, "libmobileglues.so"))
                // 否则 SDL 会从系统 GLES 获取函数，绕过 MobileGlues 的着色器转换
                putIfFile(env, "SDL_OPENGL_LIBRARY", File(nativeDir, "libmobileglues.so"))
            }
            "zink" -> {
                env["MESA_GLSL_CACHE_DIR"] = context.cacheDir.absolutePath
                env["MESA_GL_VERSION_OVERRIDE"] = "4.6"
                env["MESA_GLSL_VERSION_OVERRIDE"] = "460"
                env["force_glsl_extensions_warn"] = "true"
                env["allow_higher_compat_version"] = "true"
                env["allow_glsl_extension_directive_midshader"] = "true"
                env["POJAV_RENDERER"] = "opengles3_desktopgl_zink_kopper"
                env["LIBGL_ES"] = "3"
                env["POJAVEXEC_EGL"] = "libEGL.so"
            }
            else -> {
                env["LIBGL_ES"] = "2"
                env["POJAV_RENDERER"] = "opengles2"
            }
        }
    }

    /** 渲染器插件：按插件自身配置设置环境变量，缺失项补充与 MobileGlues/GL4ES 相同的默认值。 */
    private fun addPluginEnv(context: Context, plugin: WclRendererPlugin, env: MutableMap<String, String>) {
        env["POJAV_RENDERER"] = plugin.pojavRenderer
        env["LIBGL_ES"] = "3"
        env["POJAVEXEC_EGL"] = plugin.eglPath.ifEmpty { "libEGL.so" }
        if (File(plugin.eglPath).isFile) {
            env["LIBGL_EGL"] = plugin.eglPath
            env["SDL_EGL_LIBRARY"] = plugin.eglPath
        }
        if (File(plugin.glPath).isFile) env["SDL_OPENGL_LIBRARY"] = plugin.glPath
        env["MESA_GLSL_CACHE_DIR"] = context.cacheDir.absolutePath
        // 插件自行指定的值优先
        env.putAll(plugin.env)
        Log.i(TAG, "renderer plugin ${plugin.packageName} renderer=${plugin.pojavRenderer} egl=${plugin.eglPath} gl=${plugin.glPath}")
    }

    private fun putIfFile(env: MutableMap<String, String>, key: String, file: File) {
        if (file.isFile) env[key] = file.absolutePath
    }

    private fun setUpJavaRuntime(javaHome: File, bridge: WclBridge) {
        val home = javaHome.absolutePath
        var javaLibDir = home + javaLibDir(home)
        val jliLibDir = if (File("$javaLibDir/jli/libjli.so").isFile) "$javaLibDir/jli" else javaLibDir
        if (isJdk8(home)) {
            javaLibDir = home + "/jre" + javaLibDir(home)
        }
        val jvmDir = javaLibDir + jvmLibDir(home)
        val candidates = listOf(
            "$jliLibDir/libjli.so",
            "$jvmDir/libjvm.so",
            "$javaLibDir/libfreetype.so",
            "$javaLibDir/libverify.so",
            "$javaLibDir/libjava.so",
            "$javaLibDir/libnet.so",
            "$javaLibDir/libnio.so",
            "$javaLibDir/libawt.so",
            "$javaLibDir/libawt_headless.so",
            "$javaLibDir/libfontmanager.so",
        )
        for (path in candidates) {
            if (File(path).isFile) {
                bridge.dlopen(path)
            }
        }
        locateLibs(javaHome).forEach { file ->
            bridge.dlopen(file.absolutePath)
        }
    }

    private fun locateLibs(path: File): List<File> {
        val out = ArrayList<File>()
        val list = path.listFiles() ?: return out
        for (f in list) {
            when {
                f.isFile && f.name.endsWith(".so") -> out += f
                f.isDirectory -> out += locateLibs(f)
            }
        }
        return out
    }

    private fun setupGraphicAndSoundEngine(context: Context, plan: LaunchPlan, bridge: WclBridge) {
        val nativeDir = context.applicationInfo.nativeLibraryDir
        val openal = File(nativeDir, "libopenal.so")
        if (openal.isFile) bridge.dlopen(openal.absolutePath)
        val plugin = WclRendererPlugins.find(context, plan.rendererId)
        if (plugin != null) {
            // 先载入插件的依赖库，再载入 GL 库
            val libs = plugin.dlopen + listOf(plugin.glPath).filter { it.isNotEmpty() }
            for (path in libs) {
                if (!File(path).isFile) continue
                val handle = runCatching { bridge.dlopen(path) }.getOrNull() ?: continue
                if (path == plugin.glPath && Build.VERSION.SDK_INT < Build.VERSION_CODES.R) {
                    runCatching { Os.setenv("RENDERER_HANDLE", handle.toString(), true) }
                }
            }
            return
        }
        val glName = when (plan.rendererId) {
            "gl4es" -> "libgl4es_114.so"
            "mobileglues" -> "libmobileglues.so"
            "zink" -> "libvulkan_freedreno.so"
            else -> null
        }
        if (glName != null) {
            val gl = File(nativeDir, glName)
            if (gl.isFile) {
                val handle = bridge.dlopen(gl.absolutePath)
                if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) {
                    runCatching { Os.setenv("RENDERER_HANDLE", handle.toString(), true) }
                }
            }
        }
    }

    private fun launchJvm(context: Context, plan: LaunchPlan, javaHome: File, bridge: WclBridge) {
        val lwjgl = WclAndroidArgs.lwjglVersion(plan.classpath)
        val libraryPath = libraryPath(context, javaHome, plan.rendererId, lwjgl)
        val args = WclAndroidArgs.adapt(
            WclLaunchArgs.rebase(plan, libraryPath),
            plan.classpath,
            device(context, plan.rendererId, awtCacioJars(context, plan)),
        ).toTypedArray()
        logArgs(bridge, args)
        bridge.setLdLibraryPath(libraryPath)
        if (plan.classpath.any { "/org/lwjgl/lwjgl-sdl/" in it.replace('\\', '/') }) {
            preloadForSdlHooks(context, lwjgl, bridge)
        }
        bridge.installExitTrap()
        WclBridge.initializeHooks()
        bridge.receiveLog("Hook success\n")
        val exitCode = VMLauncher.launchJVM(args)
        bridge.onExit(exitCode)
    }

    /**
     * MC 26.3 起使用 SDL，依靠原生钩子拦截 LWJGL 的 dlsym 调用。钩子只能处理安装钩子时已加载的库，
     * JVM 之后自行加载的库不在其内，因此这两个库需提前载入。
     */
    private fun preloadForSdlHooks(context: Context, lwjgl: String, bridge: WclBridge) {
        val natives = File(WclRuntimePaths.lwjglDir(context), "$lwjgl/natives/${DeviceArch.current().abi}")
        listOf(
            File(context.applicationInfo.nativeLibraryDir, "libSDL3.so"),
            File(natives, "liblwjgl.so"),
        ).forEach { lib ->
            if (lib.isFile) bridge.dlopen(lib.absolutePath)
        }
    }

    /** 会创建 AWT 窗口的老版本所需的 Caciocavallo jar；其他版本返回空列表。 */
    private fun awtCacioJars(context: Context, plan: LaunchPlan): List<File> {
        val gameVersion = com.WCLTeam.WonderCraftLauncher.ui.wireframe.WclInstallerBridge.gameVersionOf(plan.versionId)
        if (!WclJreSupport.usesAwtWindow(gameVersion)) return emptyList()
        val jars = WclRuntimePaths.cacio8Dir(context).listFiles { f -> f.isFile && f.name.endsWith(".jar") }
            .orEmpty().sortedBy { it.name }
        Log.i(TAG, "AWT 版本 $gameVersion：启用 Caciocavallo（${jars.size} 个 jar）")
        return jars
    }

    private fun device(context: Context, rendererId: String?, cacioJars: List<File> = emptyList()) = WclAndroidArgs.Device(
        lwjglRoot = WclRuntimePaths.lwjglDir(context),
        jnaRoot = WclRuntimePaths.jnaDir(context),
        abi = DeviceArch.current().abi,
        tmpDir = context.cacheDir,
        windowWidth = CallbackBridge.windowWidth,
        windowHeight = CallbackBridge.windowHeight,
        osVersion = Build.VERSION.RELEASE,
        emulator = Build.HARDWARE == "ranchu",
        cacioJars = cacioJars,
        openGlLib = when {
            WclRendererPlugins.isPluginId(rendererId) ->
                WclRendererPlugins.find(context, rendererId)?.glPath?.takeIf { it.isNotEmpty() } ?: "libgl4es_114.so"
            rendererId == "mobileglues" -> "libmobileglues.so"
            rendererId == "zink" -> "libglxshim.so"
            else -> "libgl4es_114.so"
        },
    )

    private fun logArgs(bridge: WclBridge, args: Array<String>) {
        val redacted = LaunchConfig.redactArgs(args.toList())
        for (arg in redacted) {
            bridge.receiveLog("argument: $arg\n")
        }
    }
}
