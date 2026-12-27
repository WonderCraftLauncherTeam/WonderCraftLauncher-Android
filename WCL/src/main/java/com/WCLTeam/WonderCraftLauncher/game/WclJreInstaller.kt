package com.WCLTeam.WonderCraftLauncher.game

import android.content.Context
import android.os.Build
import android.util.Log
import com.WCLTeam.WonderCraftLauncher.engine.DeviceArch
import java.io.File
import java.io.FileOutputStream
import java.io.IOException

/**
 * 从 assets（app_runtime/java 下 jre8/17/21/25）解压内置 JRE 到 filesDir/runtime/java，
 * 并将可执行文件路径（bin/java）提供给启动计划；同时安装 JNA / LWJGL / caciocavallo。
 */
object WclJreInstaller {
    private const val TAG = "WclJreInstaller"

    sealed class Result {
        data class Ok(val javaHome: File, val javaExecutable: File, val jreId: String) : Result()
        data class Err(val message: String) : Result()
    }

    fun ensureJava(
        context: Context,
        versionId: String,
        javaPref: String?,
    ): Result {
        val prefPath = javaPref?.trim().orEmpty()
        if (prefPath.isNotEmpty() && prefPath !in WclJreSupport.BUNDLED_JRE_IDS && !prefPath.equals("Auto", ignoreCase = true)) {
            val given = File(prefPath)
            val exe = if (given.isFile) given else WclJreSupport.javaExecutable(given)
            if (exe.isFile) {
                exe.setExecutable(true, false)
                return Result.Ok(WclJreSupport.javaHomeOfExecutable(exe.absolutePath), exe, "custom")
            }
        }
        val jreId = WclJreSupport.chooseBundledJreId(versionId, prefPath)
        return try {
            val home = installJavaIfNeeded(context, jreId)
            val exe = WclJreSupport.javaExecutable(home)
            if (!exe.isFile) {
                Result.Err(WclLaunchMessages.MISSING_JAVA)
            } else {
                exe.setExecutable(true, false)
                Result.Ok(home, exe, jreId)
            }
        } catch (t: Throwable) {
            Log.e(TAG, "ensureJava failed jreId=$jreId", t)
            // 附带真实原因（如磁盘已满），否则用户仅能看到“缺少 Java”
            Result.Err("${WclLaunchMessages.MISSING_JAVA}\n原因：${t.message ?: t.javaClass.simpleName}")
        }
    }

    fun installJavaIfNeeded(context: Context, jreId: String): File {
        val assetDir = "app_runtime/java/$jreId"
        val target = WclRuntimePaths.javaHome(context, jreId)
        val assetVersion = readAssetText(context, "$assetDir/version")?.trim().orEmpty()
        val need = WclJreSupport.needsInstall(target, assetVersion) ||
            !WclJreSupport.javaExecutable(target).isFile
        if (need) {
            if (target.exists()) target.deleteRecursively()
            target.mkdirs()
            val archName = DeviceArch.current().shortName
            val binName = WclJreSupport.binArchiveName(archName)
            context.assets.open("$assetDir/universal.tar.xz").use { input ->
                WclJreSupport.uncompressTarXZ(input, target)
            }
            context.assets.open("$assetDir/$binName").use { input ->
                WclJreSupport.uncompressTarXZ(input, target)
            }
            if (!WclJreSupport.javaExecutable(target).isFile) {
                throw IOException("java executable missing after install: ${target.absolutePath}")
            }
            patchJava(context, target)
            // 全部步骤成功后才写入版本标记，中途失败则下次重新安装
            if (assetVersion.isNotEmpty()) {
                WclJreSupport.markVersion(target, assetVersion)
            }
        } else {
            // 已标记为最新时仍补充复制 awt/jsound，避免上次 patch 留下半成品
            patchJava(context, target)
        }
        val exe = WclJreSupport.javaExecutable(target)
        if (!exe.isFile) {
            throw IOException("java executable missing after install: ${target.absolutePath}")
        }
        exe.setExecutable(true, false)
        return target
    }

    /** JRE 已安装且版本与 APK 内置版本一致。APK 升级引入新版本后变为 false，需要重新安装。 */
    fun isJavaUpToDate(context: Context, jreId: String): Boolean {
        val target = WclRuntimePaths.javaHome(context, jreId)
        val assetVersion = readAssetText(context, "app_runtime/java/$jreId/version")?.trim().orEmpty()
        return !WclJreSupport.needsInstall(target, assetVersion) && WclJreSupport.javaExecutable(target).isFile
    }

    /** JNA / LWJGL / caciocavallo 是否均为 APK 内置版本。 */
    fun areExtrasUpToDate(context: Context): Boolean = listOf(
        "app_runtime/jna" to WclRuntimePaths.jnaDir(context),
        "app_runtime/lwjgl" to WclRuntimePaths.lwjglDir(context),
        "app_runtime/caciocavallo" to WclRuntimePaths.cacio8Dir(context),
        "app_runtime/caciocavallo17" to WclRuntimePaths.cacio17Dir(context),
    ).all { (asset, dir) ->
        val v = readAssetText(context, "$asset/version")?.trim() ?: return@all dir.exists()
        val f = File(dir, "version")
        f.isFile && f.readText().trim() == v
    }

    fun installRuntimeExtras(context: Context) {
        // 缺少 JNA 或 LWJGL 时游戏必然无法启动，失败时直接抛出，由启动界面显示原因
        installAssetTree(context, "app_runtime/jna", WclRuntimePaths.jnaDir(context))
        installAssetTree(context, "app_runtime/lwjgl", WclRuntimePaths.lwjglDir(context))
        runCatching { installAssetTree(context, "app_runtime/caciocavallo", WclRuntimePaths.cacio8Dir(context)) }
            .onFailure { Log.w(TAG, "install cacio8 failed: ${it.message}") }
        runCatching { installAssetTree(context, "app_runtime/caciocavallo17", WclRuntimePaths.cacio17Dir(context)) }
            .onFailure { Log.w(TAG, "install cacio17 failed: ${it.message}") }
    }

    private fun patchJava(context: Context, javaHome: File) {
        WclPack200.unpack(context.applicationInfo.nativeLibraryDir, javaHome.absolutePath)
        val libFolder = try {
            val base = WclNativeLauncher.javaLibDir(javaHome.absolutePath)
            if (WclNativeLauncher.isJdk8(javaHome.absolutePath)) "/jre$base" else base
        } catch (t: Throwable) {
            Log.w(TAG, "java lib dir resolve failed: ${t.message}")
            "/lib"
        }
        val ftIn = File(javaHome, "$libFolder/libfreetype.so.6")
        val ftOut = File(javaHome, "$libFolder/libfreetype.so")
        if (ftIn.isFile && (!ftOut.exists() || ftIn.length() != ftOut.length())) {
            ftIn.renameTo(ftOut)
        }
        copyPackagedNative(context, "libawt_xawt.so", File(javaHome, "$libFolder/libawt_xawt.so"))
        copyPackagedNative(context, "libjsound.so", File(javaHome, "$libFolder/libjsound.so"))
    }

    private fun copyPackagedNative(context: Context, soName: String, dest: File) {
        dest.parentFile?.mkdirs()
        val fromNative = File(context.applicationInfo.nativeLibraryDir, soName)
        if (fromNative.isFile && fromNative.length() > 0) {
            fromNative.copyTo(dest, overwrite = true)
            dest.setExecutable(true, false)
        }
    }

    private fun installAssetTree(context: Context, assetDir: String, target: File) {
        val version = readAssetText(context, "$assetDir/version")?.trim()
        val versionFile = File(target, "version")
        if (version != null && versionFile.isFile && versionFile.readText().trim() == version && target.exists()) {
            return
        }
        if (target.exists()) target.deleteRecursively()
        target.mkdirs()
        copyAssetDir(context, assetDir, target)
        if (version != null) File(target, "version").writeText(version)
    }

    /** 复制失败时直接抛出：版本标记尚未写入，下次将整体重新安装。 */
    private fun copyAssetDir(context: Context, assetPath: String, dest: File) {
        val children = context.assets.list(assetPath).orEmpty()
        if (children.isNotEmpty()) {
            if (!dest.isDirectory && !dest.mkdirs()) throw IOException("cannot create ${dest.absolutePath}")
            children.forEach { copyAssetDir(context, "$assetPath/$it", File(dest, it)) }
            return
        }
        // APK 内不含空目录，没有子项的条目即为文件
        dest.parentFile?.mkdirs()
        context.assets.open(assetPath).use { input ->
            FileOutputStream(dest).use { output -> input.copyTo(output) }
        }
        if (dest.name.endsWith(".so") || dest.name == "java") {
            dest.setExecutable(true, false)
        }
    }

    private fun readAssetText(context: Context, path: String): String? {
        return try {
            context.assets.open(path).bufferedReader().use { it.readText() }
        } catch (_: Throwable) {
            null
        }
    }

    fun deviceAbiName(): String {
        val abi = Build.SUPPORTED_ABIS.firstOrNull().orEmpty()
        return abi.ifEmpty { "arm64-v8a" }
    }
}
